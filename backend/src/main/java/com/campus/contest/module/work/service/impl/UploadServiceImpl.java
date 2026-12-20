package com.campus.contest.module.work.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyExecutionOptions;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.module.work.dto.UploadDtos;
import com.campus.contest.module.work.entity.FileChunkDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.UploadTaskDO;
import com.campus.contest.module.work.mapper.FileChunkMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.service.UploadService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.StorageFileNames;
import com.campus.contest.storage.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 大文件分片上传、断点续传和三阶段合并实现。
 *
 * <p>本类是整个断点续传流程的事务和并发边界。核心不变量如下：</p>
 * <ol>
 *   <li><b>分片串行化</b>：EP-047 先在短事务内 {@code SELECT upload_task ... FOR UPDATE}，
 *       校验归属、UPLOADING 和过期时间；锁内写唯一新分片路径、更新 file_chunk 和任务版本，
 *       提交后才删除旧分片路径。数据库回滚时只删除本次新路径，旧有效分片不受影响；</li>
 *   <li><b>分片唯一路径</b>：每次上传生成含 UUID 的新路径，不能覆盖固定旧路径，避免提交失败
 *       或合并读取期间物理内容被替换；</li>
 *   <li><b>合并认领</b>：阶段 1 只把 UPLOADING 条件更新为 MERGING，并把新 version 作为
 *       claimVersion；此后分片写入因任务不再是 UPLOADING 而失败，与合并严格串行；</li>
 *   <li><b>合并 I/O 在事务外</b>：阶段 2 流式读取分片、写唯一最终路径并计算整文件 SHA-256，
 *       不能长时间持有数据库连接或任务行锁；</li>
 *   <li><b>最终提交校验认领版本</b>：阶段 3 只有在 status=MERGING 且 version=claimVersion 时
 *       才能写 file 并把任务置 COMPLETED；超时恢复或重新认领后，旧进程必然更新 0 行并清理
 *       自己的最终路径；</li>
 *   <li><b>实际进展心跳</b>：updated_at 只在真实分片读取或对象上传读取字节时刷新，心跳不增加
 *       version；超过阈值无实际进展时 progress/merge 才可条件恢复为 UPLOADING；</li>
 *   <li><b>幂等指纹完整</b>：初始化幂等键绑定 fileName、totalSize、sha256、chunkSize，
 *       任意字段变化都不能复用旧结果。</li>
 * </ol>
 */
@Slf4j
@Service
public class UploadServiceImpl implements UploadService {

    /** 默认分片大小 5 MiB；与前端 DEFAULT_UPLOAD_CHUNK_SIZE 和 OpenAPI 保持一致。 */
    private static final int DEFAULT_CHUNK_SIZE = 5 * 1024 * 1024;
    /** 最小 1 KiB、最大 20 MiB，限制过细分片造成高频数据库写入，也防止单片过大占用内存。 */
    private static final int MIN_CHUNK_SIZE = 1024;
    private static final int MAX_CHUNK_SIZE = 20 * 1024 * 1024;
    /** 单个上传任务最大 5 GiB，与接口上限和 Nginx 2 GiB 请求边界外的整体设计保持一致。 */
    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024 * 1024;

    /** upload_task.status 的数据库数值定义。 */
    private static final int STATUS_UPLOADING = 1;
    private static final int STATUS_MERGING = 2;
    private static final int STATUS_DONE = 3;
    private static final int STATUS_FAILED = 4;

    /** 允许执行文件类维护性操作的角色/数据范围。 */
    private static final String ADMIN_ROLE = "ADMIN";
    private static final String SCOPE_ALL = "ALL";
    /** 幂等作用域中的稳定操作名，不能随接口文案变化。 */
    private static final String OP_INIT = "UPLOAD_INIT";
    private static final String OP_MERGE = "UPLOAD_MERGE";
    /** 初始化/合并幂等结果保留时间。 */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    /** 合并幂等执行锁和续租周期，避免长合并期间幂等锁先过期。 */
    private static final Duration MERGE_LOCK_TTL = Duration.ofMinutes(5);
    private static final Duration MERGE_RENEW_INTERVAL = Duration.ofSeconds(60);
    /** MERGING 无实际进展超过该时间才允许恢复为 UPLOADING；实际读/写数据会刷新 updated_at。 */
    private static final Duration MERGE_STALE_AFTER = Duration.ofMinutes(10);
    /** 分片流式合并期间每 30 秒尝试一次条件心跳，心跳失败即视为认领丢失。 */
    private static final long HEARTBEAT_INTERVAL_NANOS =
            Duration.ofSeconds(30).toNanos();
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;
    /** 最终事务遇到并发唯一键冲突时最多在新事务重查两次；旧合并进程不会覆盖新结果。 */
    private static final int MAX_CONFLICT_RESOLUTION_ATTEMPTS = 2;
    /** 物理清理最多尝试三次，之后 WARN 留痕而不是无限占用请求线程。 */
    private static final int STORAGE_CLEANUP_ATTEMPTS = 3;
    private static final String FILE_CONFLICT_MESSAGE =
            "文件内容与现有记录冲突，当前无法继续上传";

    /** upload_task 表访问：行锁查询、状态/版本条件更新。 */
    private final UploadTaskMapper uploadTaskMapper;
    /** file_chunk 分片记录访问：每片路径、摘要和有效性依据。 */
    private final FileChunkMapper fileChunkMapper;
    /** file 元数据访问：同内容去重、软删除恢复和最终登记。 */
    private final FileMapper fileMapper;
    /** 物理对象存储：分片写/读、最终路径写入、进度回调和失败清理。 */
    private final StorageService storageService;
    /** 从安全上下文取得当前用户，所有归属校验使用服务端身份而不是客户端参数。 */
    private final CurrentUserProvider currentUserProvider;
    /** 公共幂等服务，负责 init/merge 的同键复用、指纹冲突检测和长事务续租。 */
    private final IdempotencyService idempotencyService;
    /** 显式短事务模板：分片行锁、认领、最终提交等必须有清晰且独立的提交边界。 */
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /** 构造器注入所有持久化、存储、鉴权、幂等、事务和时钟依赖，便于集成测试使用隔离实现。 */
    public UploadServiceImpl(
            UploadTaskMapper uploadTaskMapper,
            FileChunkMapper fileChunkMapper,
            FileMapper fileMapper,
            StorageService storageService,
            CurrentUserProvider currentUserProvider,
            IdempotencyService idempotencyService,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.uploadTaskMapper = uploadTaskMapper;
        this.fileChunkMapper = fileChunkMapper;
        this.fileMapper = fileMapper;
        this.storageService = storageService;
        this.currentUserProvider = currentUserProvider;
        this.idempotencyService = idempotencyService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * EP-046 初始化上传任务或判定秒传。
     *
     * <p>先把请求组装成完整幂等指纹，再由 IdempotencyService 在用户维度执行：相同 key + 相同指纹
     * 返回历史结果；相同 key + 任意字段变化由幂等层判定冲突。真正创建任务在短事务内完成：
     * 查同内容文件、判断本人复用/他人冲突、计算总分片数并插入 UPLOADING 任务。</p>
     */
    @Override
    public UploadDtos.InitResponse init(UploadDtos.InitRequest request, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        Long uploaderId = currentUserProvider.requireUserId();

        // 指纹必须覆盖所有会影响后续行为的输入字段；特别包含 chunkSize，刷新后 chunkSize 变化
        // 不能复用旧 INIT_PENDING 幂等结果。
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("file_name", request == null ? null : request.getFileName());
        fingerprint.put("total_size", request == null ? null : request.getTotalSize());
        fingerprint.put("sha256", request == null ? null : request.getSha256());
        fingerprint.put("chunk_size", request == null ? null : request.getChunkSize());

        return idempotencyService.execute(
                userScope(uploaderId),
                OP_INIT,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                UploadDtos.InitResponse.class,
                () -> requiredTransaction(() -> doInit(request, uploaderId))
        );
    }

    /**
     * EP-047 上传单个分片。
     *
     * <p>物理写入放在数据库短事务内，依靠 upload_task 行锁与其他分片、取消和合并认领串行。
     * 每次生成唯一 newPath：</p>
     * <ul>
     *   <li>事务回滚或任意异常：删除本次 newPath，旧 chunk_path 和旧物理文件完全不变；</li>
     *   <li>事务提交成功：再按有限次数清理旧 chunk_path，失败只 WARN，不影响已提交的新分片；</li>
     *   <li>清理必须发生在提交之后，不能持有任务行锁进行可能很慢的对象删除。</li>
     * </ul>
     */
    @Override
    public UploadDtos.ChunkResponse uploadChunk(
            Long uploadId,
            Integer chunkIndex,
            String expectedSha256,
            byte[] body
    ) {
        if (body == null || body.length == 0) {
            throw new BizException("分片内容为空");
        }
        // 客户端通过 X-Chunk-SHA256 声明的摘要与 body 重算值在写入前比对，防止错误字节落盘。
        String actualSha256 = sha256(body);
        Long uploaderId = currentUserProvider.requireUserId();
        String newPath = newChunkPath(uploadId, chunkIndex);

        ChunkTransactionResult committed;
        try {
            committed = requiredTransaction(() -> doUploadChunk(
                    uploadId,
                    chunkIndex,
                    expectedSha256,
                    actualSha256,
                    body,
                    newPath,
                    uploaderId
            ));
        } catch (RuntimeException exception) {
            // 事务没有提交（包括锁等待、状态变化或数据库异常）时，仅删除本次唯一新路径。
            cleanupStorageWithRetry(newPath, uploadId, chunkIndex, "chunk-write-rollback");
            throw exception;
        }

        // 事务已提交，数据库已指向 newPath；旧路径此时才允许清理，且失败不能回滚成功。
        if (committed.oldPath() != null && !Objects.equals(committed.oldPath(), newPath)) {
            cleanupStorageWithRetry(
                    committed.oldPath(),
                    uploadId,
                    chunkIndex,
                    "old-chunk"
            );
        }
        return committed.response();
    }

    /**
     * EP-048 查询上传进度。
     *
     * <p>若读取到 MERGING 且 updated_at 超过失联阈值，会尝试条件恢复为 UPLOADING。
     * 无论本次恢复是否抢到，都重新读取任务，避免并发恢复时返回旧 MERGING 快照。
     * missing_chunks 来自有效分片行而不是任务冗余计数，断点续传判断以分片表为准。</p>
     */
    @Override
    public UploadDtos.ProgressResponse progress(Long uploadId) {
        UploadTaskDO task = requireTask(uploadId);
        LocalDateTime now = now();
        if (isMergingStale(task, now)) {
            recoverStaleMerging(task.getId(), task.getVersion(), now);
            // 即使本次条件更新输给了并发请求，也必须读取恢复后的最新状态。
            task = requireTask(uploadId);
        }
        List<FileChunkDO> activeChunks = activeChunks(uploadId);

        UploadDtos.ProgressResponse response = new UploadDtos.ProgressResponse();
        response.setUploadId(String.valueOf(uploadId));
        response.setStatus(statusName(task.getStatus()));
        response.setTotalChunks(task.getTotalChunks());
        response.setUploadedChunks(activeChunks.size());
        response.setMissingChunks(findMissingChunks(task.getTotalChunks(), activeChunks));
        response.setExpiresAt(task.getExpireAt() == null
                ? null
                : task.getExpireAt().atZone(TimeConfig.BUSINESS_ZONE).toInstant());
        return response;
    }

    /**
     * EP-049 幂等合并入口。
     *
     * <p>幂等作用域按 uploadId + version 组成请求指纹；同 key 重试复用已受理结果，
     * 使用较长的幂等锁 TTL 和自动续租，避免超过普通接口锁时长。</p>
     */
    @Override
    public UploadDtos.MergeResponse merge(
            Long uploadId,
            UploadDtos.MergeRequest request,
            String idempotencyKey
    ) {
        String key = requireIdempotencyKey(idempotencyKey);
        Long currentUserId = currentUserProvider.requireUserId();
        requireTask(uploadId);

        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("upload_id", String.valueOf(uploadId));
        fingerprint.put("version", request == null ? null : request.getVersion());

        return idempotencyService.execute(
                userScope(currentUserId),
                OP_MERGE,
                key,
                fingerprint,
                IDEMPOTENCY_TTL,
                new IdempotencyExecutionOptions(MERGE_LOCK_TTL, MERGE_RENEW_INTERVAL),
                UploadDtos.MergeResponse.class,
                () -> mergeOnce(uploadId, request, currentUserId)
        );
    }

    /**
     * 放弃上传。
     *
     * <p>先在短事务内锁任务、检查状态、删除 file_chunk 行并把任务置 FAILED + deleted=1；
     * 只有数据库提交后，才清理本次返回的物理分片路径。MERGING 与 COMPLETED 都会被拒绝。</p>
     */
    @Override
    public void abort(Long uploadId) {
        Long currentUserId = currentUserProvider.requireUserId();
        AbortTransactionResult result = requiredTransaction(() -> doAbort(uploadId, currentUserId));
        for (FileChunkDO chunk : result.chunks()) {
            cleanupStorageWithRetry(
                    chunk.getChunkPath(),
                    uploadId,
                    chunk.getChunkIndex(),
                    "aborted-chunk"
            );
        }
    }

    /**
     * 在调用方开启的短事务内创建上传任务。
     *
     * <p>初始化只确定“怎么传”，不创建任何分片或 file 行。顺序：校验文件名/大小/SHA-256/chunkSize，
     * 查询同内容文件，处理本人秒传或他人冲突，最后计算总分片数并插入 UPLOADING 任务。
     * 若同内容属于本人且已软删除，允许新建任务，最终提交时再恢复原 file 行。</p>
     */
    private UploadDtos.InitResponse doInit(UploadDtos.InitRequest request, Long uploaderId) {
        // totalSize 的 null 检查必须先于 safeName，避免构造不完整请求时出现误导性文件名错误。
        if (request == null || request.getTotalSize() == null) {
            throw invalid("文件名和文件大小不能为空");
        }
        String fileName = requireSafeOriginalName(request.getFileName());
        if (request.getTotalSize() <= 0 || request.getTotalSize() > MAX_FILE_SIZE) {
            throw invalid("文件大小不合法（最大 5 GiB）");
        }
        String sha256 = requireFileSha256(request.getSha256());
        int chunkSize = request.getChunkSize() == null ? DEFAULT_CHUNK_SIZE : request.getChunkSize();
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > MAX_CHUNK_SIZE) {
            throw invalid("分片大小不合法（1 KiB ~ 20 MiB）");
        }

        UploadDtos.InitResponse response = new UploadDtos.InitResponse();
        response.setChunkSize(chunkSize);

        FileDO existing = findFileByContent(sha256);
        if (existing != null) {
            if (!isDeleted(existing)) {
                if (Objects.equals(existing.getUploaderId(), uploaderId)) {
                    // 本人有效文件命中秒传：返回原 fileId，totalChunks=0 表示无需创建任务。
                    response.setInstant(true);
                    response.setFileId(String.valueOf(existing.getId()));
                    response.setTotalChunks(0);
                    return response;
                }
                throw fileContentConflict();
            }
            if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                throw fileContentConflict();
            }
            // 本人已删除的内容允许重新上传。此时不立刻恢复 file 行，而等合并成功时在同一最终事务中
            // 条件恢复，避免用户只上传一半就把已删除文件重新暴露出来。
        }

        // 向上取整计算总分片；totalSize 上限保证结果一定落在 int 范围。
        int totalChunks = (int) ((request.getTotalSize() + chunkSize - 1) / chunkSize);
        LocalDateTime now = now();
        UploadTaskDO task = new UploadTaskDO();
        task.setFileName(fileName);
        task.setTotalSize(request.getTotalSize());
        task.setChunkSize(chunkSize);
        task.setTotalChunks(totalChunks);
        task.setUploadedChunks(0);
        task.setExpectedSha256(sha256);
        task.setStatus(STATUS_UPLOADING);
        task.setExpireAt(now.plusDays(1));
        task.setUploaderId(uploaderId);
        task.setCreatedAt(now);
        task.setCreatedBy(uploaderId);
        task.setDeleted(0);
        task.setVersion(0);
        uploadTaskMapper.insert(task);

        response.setUploadId(String.valueOf(task.getId()));
        response.setTotalChunks(totalChunks);
        return response;
    }

    /**
     * 在任务行锁保护下写入一个唯一新分片。
     *
     * <p>顺序不可随意交换：锁定并校验任务 -> 校验分片范围/大小/摘要 -> 写入新物理路径 ->
     * upsert 分片记录 -> 重算有效分片数 -> 条件更新任务 version/uploaded_chunks。
     * 读分片行要求 upload_task 仍为 UPLOADING，使合并认领和分片写入互斥。</p>
     *
     * @return 新响应和事务提交后待删除的旧路径；旧路径不能在当前事务提交前删除
     */
    private ChunkTransactionResult doUploadChunk(
            Long uploadId,
            Integer chunkIndex,
            String expectedSha256,
            String actualSha256,
            byte[] body,
            String newPath,
            Long uploaderId
    ) {
        UploadTaskDO task = uploadTaskMapper.selectByIdForUpdate(uploadId);
        requireLockedTask(task, uploaderId);
        requireUploading(task);
        requireNotExpired(task);
        // 分片序号从 0 开始，必须落在 [0, totalChunks) 闭开区间。
        if (chunkIndex == null || chunkIndex < 0 || chunkIndex >= task.getTotalChunks()) {
            throw invalid("分片序号越界");
        }
        if (body.length > task.getChunkSize()) {
            throw invalid("分片大小超过限制");
        }
        // expectedSha256 是请求头声明值，actualSha256 是服务端重算值；不一致时 422 且不落盘。
        validateChunkSha256Header(chunkIndex, expectedSha256, actualSha256);

        // 查询包含历史/有效状态的行，但后续写入始终使用新路径；oldPath 仅在事务提交后清理。
        FileChunkDO chunk = fileChunkMapper.selectOne(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
                        .eq(FileChunkDO::getChunkIndex, chunkIndex)
                        .last("limit 1")
        );
        String oldPath = chunk == null ? null : chunk.getChunkPath();
        LocalDateTime now = now();

        // 写唯一新路径；数据库回滚时只删除这个新路径，旧有效分片保持不变。
        storageService.write(newPath, new java.io.ByteArrayInputStream(body));

        if (chunk == null) {
            // 新建分片行，唯一键 (upload_id, chunk_index) 继续充当并发/数据损坏的最后保护。
            chunk = new FileChunkDO();
            chunk.setUploadId(uploadId);
            chunk.setChunkIndex(chunkIndex);
            chunk.setChunkSize(body.length);
            chunk.setChunkPath(newPath);
            chunk.setSha256(actualSha256);
            chunk.setStatus(1);
            chunk.setCreatedAt(now);
            chunk.setCreatedBy(uploaderId);
            chunk.setUpdatedAt(now);
            chunk.setUpdatedBy(uploaderId);
            chunk.setDeleted(0);
            chunk.setVersion(0);
            fileChunkMapper.insert(chunk);
        } else {
            // 同分片重传：更新指向本次新路径并递增 version；旧路径在提交后由调用方清理。
            chunk.setChunkSize(body.length);
            chunk.setChunkPath(newPath);
            chunk.setSha256(actualSha256);
            chunk.setStatus(1);
            chunk.setUpdatedAt(now);
            chunk.setUpdatedBy(uploaderId);
            chunk.setVersion(nextVersion(chunk.getVersion()));
            fileChunkMapper.updateById(chunk);
        }

        List<FileChunkDO> activeChunks = activeChunks(uploadId);
        int nextTaskVersion = nextVersion(task.getVersion());
        // 以锁内读到的 version 作为条件，进一步确保没有越过本事务的快照。
        int updated = uploadTaskMapper.update(
                null,
                Wrappers.<UploadTaskDO>lambdaUpdate()
                        .eq(UploadTaskDO::getId, uploadId)
                        .eq(UploadTaskDO::getStatus, STATUS_UPLOADING)
                        .eq(UploadTaskDO::getVersion, task.getVersion())
                        .eq(UploadTaskDO::getDeleted, 0)
                        .set(UploadTaskDO::getUploadedChunks, activeChunks.size())
                        .set(UploadTaskDO::getVersion, nextTaskVersion)
                        .set(UploadTaskDO::getUpdatedAt, now)
                        .set(UploadTaskDO::getUpdatedBy, uploaderId)
        );
        if (updated != 1) {
            throw uploadStateChanged();
        }

        UploadDtos.ChunkResponse response = new UploadDtos.ChunkResponse();
        response.setUploadId(String.valueOf(uploadId));
        response.setChunkIndex(chunkIndex);
        response.setReceived(activeChunks.size());
        response.setMissingChunks(findMissingChunks(task.getTotalChunks(), activeChunks));
        return new ChunkTransactionResult(response, oldPath);
    }

    /**
     * 放弃 UPLOADING 任务的数据库部分。
     *
     * <p>在行锁下检查归属和状态：MERGING 返回 upload-merge-in-progress，COMPLETED 返回
     * upload-already-completed，其余非 UPLOADING 返回状态错误。保存待清理物理路径后物理删除
     * file_chunk 行、逻辑删除任务并置 FAILED；物理对象清理在事务外执行。</p>
     */
    private AbortTransactionResult doAbort(Long uploadId, Long currentUserId) {
        UploadTaskDO task = uploadTaskMapper.selectByIdForUpdate(uploadId);
        requireLockedTask(task, currentUserId);
        // abort 与合并认领互斥：MERGING 期间不允许删除数据库分片或物理对象。
        if (isMerging(task)) {
            throw new BizException(
                    409,
                    "上传任务正在合并，不能取消",
                    Map.of("reason", "upload-merge-in-progress")
            );
        }
        if (isCompleted(task)) {
            throw new BizException(
                    409,
                    "上传任务已完成，不能取消",
                    Map.of("reason", "upload-already-completed")
            );
        }
        requireUploading(task);
        // 先读出物理路径，删除数据库行后仍能在事务外按不可变快照清理对象。
        List<FileChunkDO> chunks = fileChunkMapper.selectList(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
        fileChunkMapper.delete(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
        // 任务用 FAILED + deleted=1 表达已放弃；后续 requireTask 会按不存在处理。
        LocalDateTime now = now();
        task.setStatus(STATUS_FAILED);
        task.setDeleted(1);
        task.setDeletedAt(now);
        task.setUpdatedAt(now);
        task.setUpdatedBy(currentUserId);
        task.setVersion(nextVersion(task.getVersion()));
        uploadTaskMapper.updateById(task);
        return new AbortTransactionResult(chunks);
    }

    /**
     * 一次合并流程编排。
     *
     * <p>严格分为三阶段：预检与认领（短事务） -> 流式合并 I/O（无数据库长事务） ->
     * 最终元数据提交（短事务）。每一阶段的异常都只清理本次产生的唯一最终路径和（在确定认领仍有效时）
     * 数据库分片记录，不能误删其他进程的新结果。</p>
     */
    private UploadDtos.MergeResponse mergeOnce(
            Long uploadId,
            UploadDtos.MergeRequest request,
            Long currentUserId
    ) {
        MergePreflight preflight = prepareMerge(uploadId, request);
        // 已完成任务直接按幂等结果返回，不重新读取/校验分片或写对象。
        if (isCompleted(preflight.task())) {
            if (preflight.task().getFileId() == null) {
                throw uploadStateChanged();
            }
            return mergeCompleted(uploadId, preflight.task().getFileId());
        }
        // 阶段 1：条件认领，把 UPLOADING + expectedVersion 原子推进到 MERGING + claimVersion。
        MergeClaim claim = claimMerge(
                preflight.task().getId(),
                preflight.task().getVersion()
        );
        // 最终对象路径包含 claimVersion 和随机 UUID，既不覆盖旧对象，又能区分不同合并尝试。
        String finalPath = finalObjectPath(uploadId, claim.claimVersion());

        String actualSha256;
        try {
            // 阶段 2：流式合并，不持有数据库事务；ProgressInputStream 在实际读取/上传时刷新心跳。
            actualSha256 = mergeChunksToPath(
                    uploadId,
                    claim,
                    preflight.chunks(),
                    finalPath
            );
        } catch (ClaimLostException exception) {
            // 认领已经过期/被恢复/被其他合并接管：只删本次路径，禁止改任务状态。
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-claim-lost");
            throw uploadStateChanged();
        } catch (RuntimeException exception) {
            // I/O 或临时失败先尝试将 MERGING 恢复为 UPLOADING；如果 claim 已失效则不再改状态。
            boolean restored = resetMergingToUploading(uploadId, claim.claimVersion());
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-failed");
            if (!restored) {
                throw uploadStateChanged();
            }
            log.error(
                    "合并分片失败：uploadId={}, claimVersion={}, traceId={}",
                    uploadId,
                    claim.claimVersion(),
                    currentTraceId(),
                    exception
            );
            throw new BizException(500, "合并分片失败，请稍后重试");
        }

        // 整文件摘要不符属于不可恢复内容错误：条件标记 FAILED 后清理分片对象，要求客户端重传。
        if (!actualSha256.equalsIgnoreCase(preflight.task().getExpectedSha256())) {
            boolean failed = markMergingFailedAndDeleteChunkRows(uploadId, claim.claimVersion());
            cleanupStorageWithRetry(finalPath, uploadId, null, "file-sha-mismatch");
            if (!failed) {
                throw uploadStateChanged();
            }
            cleanupChunkObjects(uploadId, preflight.chunks(), "file-sha-mismatch");
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("reason", "file-sha256-mismatch");
            detail.put("expectedSha256", preflight.task().getExpectedSha256());
            detail.put("actualSha256", actualSha256);
            throw new BizException(422, "整文件 SHA-256 校验失败，请重新上传", detail);
        }

        FinalizationResult finalized;
        try {
            // 阶段 3：唯一真正把任务写成 COMPLETED 并准备/恢复 file 行的事务。
            finalized = finalizeWithConflictRetry(
                    uploadId,
                    claim.claimVersion(),
                    finalPath,
                    actualSha256
            );
        } catch (ClaimLostException exception) {
            // 最终事务回滚后，如果 claimVersion 已不是当前认领，只清理自己的最终对象。
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-claim-lost");
            throw uploadStateChanged();
        } catch (RuntimeException exception) {
            // 只有本进程的认领仍有效时才把任务记 FAILED 并清理分片，避免干扰新合并进程。
            boolean failed = markMergingFailedAndDeleteChunkRows(uploadId, claim.claimVersion());
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-finalize-failed");
            if (failed) {
                cleanupChunkObjects(uploadId, preflight.chunks(), "merge-finalize-failed");
            }
            log.error(
                    "合并文件元数据写入失败：uploadId={}, claimVersion={}, traceId={}",
                    uploadId,
                    claim.claimVersion(),
                    currentTraceId(),
                    exception
            );
            throw new BizException(500, "文件上传完成阶段失败，请稍后重试");
        }

        // 同内容已属于其他用户时，最终事务已经条件标记 FAILED/删除分片行，本次最终路径必须删除。
        if (finalized.outcome() == FinalizationOutcome.CONFLICT) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "file-content-conflict");
            cleanupChunkObjects(uploadId, preflight.chunks(), "file-content-conflict");
            throw fileContentConflict();
        }
        // 复用本人已有文件时，本次合并生成的最终对象没有任何 file 行引用，必须清理。
        if (finalized.outcome() == FinalizationOutcome.REUSED_EXISTING) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "duplicate-merged-object");
        }
        // 最终事务已提交，file 行已经指向新对象；此后清理的只是分片，不是 finalPath。
        cleanupChunkObjects(uploadId, preflight.chunks(), "merge-completed");

        return mergeCompleted(uploadId, finalized.fileId());
    }

    /**
     * 合并前只读预检。
     *
     * <p>预检不是认领，因此之后分片版本仍可能变化；它负责尽早给出稳定错误：</p>
     * <ul>
     *   <li>已完成任务直接返回，允许幂等重放；</li>
     *   <li>MERGING 且无实际进展超过阈值时尝试条件恢复，但恢复败给并发后必须重新读取；</li>
     *   <li>核对请求携带的 version、过期时间、缺失分片和每个分片对象摘要；</li>
     *   <li>失败详情返回 missing/invalid/retryChunks，客户端只重传需要重传的分片。</li>
     * </ul>
     */
    private MergePreflight prepareMerge(Long uploadId, UploadDtos.MergeRequest request) {
        UploadTaskDO task = requireTask(uploadId);
        if (isCompleted(task) && task.getFileId() != null) {
            return new MergePreflight(task, List.of());
        }
        if (isMerging(task)) {
            LocalDateTime now = now();
            if (isMergingStale(task, now)) {
                // 条件恢复可能输给并发恢复/重新认领；无论是否成功都重新读取，不能拿旧快照判断。
                recoverStaleMerging(task.getId(), task.getVersion(), now);
                task = requireTask(uploadId);
            }
            if (isMerging(task)) {
                throw new BizException(
                        409,
                        "上传任务正在合并，请稍后查询进度",
                        Map.of("reason", "upload-merge-in-progress")
                );
            }
        }
        if (isCompleted(task)) {
            if (task.getFileId() == null) {
                throw uploadStateChanged();
            }
            return new MergePreflight(task, List.of());
        }
        if (!Objects.equals(task.getStatus(), STATUS_UPLOADING)) {
            throw new BizException(
                    409,
                    "当前任务不在上传中状态",
                    Map.of("reason", "upload-status-invalid", "status", statusName(task.getStatus()))
            );
        }
        requireNotExpired(task);
        if (request != null && request.getVersion() != null
                && !Objects.equals(request.getVersion(), task.getVersion())) {
            throw uploadStateChanged();
        }

        List<FileChunkDO> chunks = activeChunks(uploadId);
        List<Integer> missingChunks = findMissingChunks(task.getTotalChunks(), chunks);
        // 仅有分片行还不够：重新读取对象并核对 SHA-256，防止存储层损坏或旧实现覆盖。
        List<Integer> invalidChunks = verifyChunkChecksums(chunks);
        if (!missingChunks.isEmpty() || !invalidChunks.isEmpty()) {
            Set<Integer> retryChunks = new LinkedHashSet<>(missingChunks);
            retryChunks.addAll(invalidChunks);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("missingChunks", missingChunks);
            detail.put("invalidChunks", invalidChunks);
            detail.put("retryChunks", new ArrayList<>(retryChunks));
            throw new BizException(409, "分片校验未通过，请重传 retryChunks 中的分片", detail);
        }
        return new MergePreflight(task, chunks);
    }

    /**
     * 阶段 1：条件认领合并。
     *
     * <p>锁定任务后重新验证所有者、过期时间、UPLOADING 和 expectedVersion，然后以
     * {@code WHERE status=UPLOADING AND version=expectedVersion AND deleted=0} 更新为 MERGING。
     * 新版本号就是 claimVersion，后续所有心跳、失败恢复和最终提交都必须携带它。若条件更新
     * 返回 0，说明分片请求或其他合并已推进版本，返回 upload-state-changed，不把版本变化误判为其他状态。</p>
     */
    private MergeClaim claimMerge(Long uploadId, int expectedVersion) {
        return requiredTransaction(() -> {
            UploadTaskDO current = uploadTaskMapper.selectByIdForUpdate(uploadId);
            if (current == null || isDeletedTask(current)) {
                throw uploadStateChanged();
            }
            requireTaskOwner(current, currentUserProvider.requireUserId());
            requireNotExpired(current);
            if (isMerging(current)) {
                throw new BizException(
                        409,
                        "上传任务正在合并，请稍后查询进度",
                        Map.of("reason", "upload-merge-in-progress")
                );
            }
            if (!Objects.equals(current.getStatus(), STATUS_UPLOADING)) {
                throw uploadStateChanged();
            }
            if (!Objects.equals(current.getVersion(), expectedVersion)) {
                throw uploadStateChanged();
            }
            // 认领会让版本 +1；status 与 version 在同一个 UPDATE 中原子切换。
            int claimVersion = nextVersion(expectedVersion);
            LocalDateTime now = now();
            int updated = uploadTaskMapper.update(
                    null,
                    Wrappers.<UploadTaskDO>lambdaUpdate()
                            .eq(UploadTaskDO::getId, uploadId)
                            .eq(UploadTaskDO::getStatus, STATUS_UPLOADING)
                            .eq(UploadTaskDO::getVersion, expectedVersion)
                            .eq(UploadTaskDO::getDeleted, 0)
                            .set(UploadTaskDO::getStatus, STATUS_MERGING)
                            .set(UploadTaskDO::getVersion, claimVersion)
                            .set(UploadTaskDO::getUpdatedAt, now)
            );
            if (updated != 1) {
                throw uploadStateChanged();
            }
            return new MergeClaim(claimVersion);
        });
    }

    /**
     * 阶段 2：流式读取全部分片并写入唯一最终路径，同时计算整文件 SHA-256。
     *
     * <p>输出流由存储层提供进度回调；本地读取分片每满 30 秒调用一次 heartbeatMerging，
     * 对象存储上传临时文件时 ProgressInputStream 也按真实网络读取触发同一回调。心跳只更新
     * updated_at，不增加 version；条件不符会抛 ClaimLostException，立即停止继续写并向最终事务
     * 传递“认领失效”。</p>
     *
     * @return 本次合并内容重新计算的 SHA-256，用于与初始化时 expectedSha256 比对
     */
    private String mergeChunksToPath(
            Long uploadId,
            MergeClaim claim,
            List<FileChunkDO> chunks,
            String finalPath
    ) {
        // 进度回调不创建独立线程：只有实际读取/上传字节时才尝试续约，保证“进展”真实。
        Runnable storageProgress = () -> {
            if (!heartbeatMerging(uploadId, claim.claimVersion())) {
                throw new ClaimLostException();
            }
        };
        try (OutputStream rawOut = storageService.create(finalPath, storageProgress)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestOutputStream out = new DigestOutputStream(rawOut, digest)) {
                byte[] buffer = new byte[64 * 1024];
                long lastHeartbeat = System.nanoTime();
                // activeChunks 已按 chunkIndex 升序，因此顺序固定为 0,1,...，避免分片重排。
                for (FileChunkDO chunk : chunks) {
                    try (InputStream in = storageService.open(chunk.getChunkPath())) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                            // 这里以时间间隔而不是每块 buffer 触发，避免每个 64 KiB 都访问数据库。
                            long nowNanos = System.nanoTime();
                            if (nowNanos - lastHeartbeat >= HEARTBEAT_INTERVAL_NANOS) {
                                if (!heartbeatMerging(uploadId, claim.claimVersion())) {
                                    throw new ClaimLostException();
                                }
                                lastHeartbeat = nowNanos;
                            }
                        }
                    }
                }
            }
            return toHex(digest.digest());
        } catch (ClaimLostException exception) {
            throw exception;
        } catch (Exception exception) {
            // 某些 SDK 会把回调中抛出的 ClaimLostException 包装为 IOException，需要沿 cause 链还原。
            ClaimLostException claimLost = findClaimLost(exception);
            if (claimLost != null) {
                throw claimLost;
            }
            throw new IllegalStateException("流式合并分片失败", exception);
        }
    }

    /** 沿异常 cause 链寻找 ClaimLostException，避免把“认领失效”误判成普通 500 合并失败。 */
    private ClaimLostException findClaimLost(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof ClaimLostException claimLost) {
                return claimLost;
            }
            current = current.getCause();
        }
        return null;
    }

    /**
     * 刷新 MERGING 任务的实际进展时间。
     *
     * <p>条件必须同时匹配 id、status=MERGING、claimVersion 和 deleted=0；心跳只写 updated_at，
     * 故意不增加 version，因此 claimVersion 在整次合并期间保持稳定。更新 0 行表示任务已被
     * 超时回收、取消或新合并接管，调用方必须把它当成认领丢失。</p>
     */
    private boolean heartbeatMerging(Long uploadId, int claimVersion) {
        Boolean updated = transactionTemplate.execute(status -> {
            int rows = uploadTaskMapper.update(
                    null,
                    Wrappers.<UploadTaskDO>lambdaUpdate()
                            .eq(UploadTaskDO::getId, uploadId)
                            .eq(UploadTaskDO::getStatus, STATUS_MERGING)
                            .eq(UploadTaskDO::getVersion, claimVersion)
                            .eq(UploadTaskDO::getDeleted, 0)
                            .set(UploadTaskDO::getUpdatedAt, now())
            );
            return rows == 1;
        });
        return Boolean.TRUE.equals(updated);
    }

    /**
     * 最终事务的唯一键冲突重试。
     *
     * <p>每次尝试都由 TransactionTemplate 开启全新事务，避免在一个已标记回滚/旧快照的事务中
     * 重查唯一键结果。唯一键异常或条件恢复未命中（ResolutionRetryException）会回滚当前尝试，
     * 下一次重新读取 file/upload_task 的最新已提交状态。</p>
     */
    private FinalizationResult finalizeWithConflictRetry(
            Long uploadId,
            int claimVersion,
            String finalPath,
            String sha256
    ) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt < MAX_CONFLICT_RESOLUTION_ATTEMPTS; attempt++) {
            try {
                return requiredTransaction(() -> doFinalize(
                        uploadId,
                        claimVersion,
                        finalPath,
                        sha256
                ));
            } catch (ResolutionRetryException | DataIntegrityViolationException exception) {
                lastFailure = exception;
                // 当前事务已完整回滚；下一轮会进入新事务，从新快照重新读取唯一键结果。
            }
        }
        throw lastFailure == null
                ? new IllegalStateException("文件冲突无法解析")
                : lastFailure;
    }

    /**
     * 阶段 3：在单个短事务中提交最终 file 和任务状态。
     *
     * <p>必须先锁 upload_task 并验证 claimVersion 仍有效；随后按 file 唯一键状态走四条路径：</p>
     * <ul>
     *   <li>本人有效文件存在：复用其 fileId，任务条件 COMPLETED；</li>
     *   <li>本人软删除文件存在：条件恢复原 file 行并指向 finalPath，再 COMPLETED；</li>
     *   <li>他人同内容文件存在：任务条件 FAILED，不能泄露或复用他人 file；</li>
     *   <li>不存在：插入新 file 行，再条件 COMPLETED。</li>
     * </ul>
     *
     * <p>任何分支写任务状态时都再次要求 status=MERGING + claimVersion。若旧合并进程超时后
     * 恢复执行，本事务会因条件不满足而回滚，file 行不会保留，调用方再清理 finalPath。</p>
     */
    private FinalizationResult doFinalize(
            Long uploadId,
            int claimVersion,
            String finalPath,
            String sha256
    ) {
        UploadTaskDO task = uploadTaskMapper.selectByIdForUpdate(uploadId);
        if (!claimStillValid(task, claimVersion)) {
            throw new ClaimLostException();
        }

        // 读取包含软删除行的唯一内容记录；后续归属和 deleted 组合决定复用、恢复或冲突。
        FileDO existing = findFileByContent(sha256);
        LocalDateTime now = now();
        Long uploaderId = task.getUploaderId();

        if (existing != null) {
            if (!isDeleted(existing)) {
                if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                    // 不同用户同内容：标记本次上传失败，绝不把他人 fileId 返回给当前用户。
                    updateTaskFailedConditionally(uploadId, claimVersion, now, uploaderId);
                    deleteChunkRows(uploadId);
                    return new FinalizationResult(
                            FinalizationOutcome.CONFLICT,
                            existing.getId()
                    );
                }
                // 本人已有文件：任务记录最终指向已存在 file，本次 finalPath 随后由调用方清理。
                updateTaskCompletedConditionally(
                        uploadId,
                        claimVersion,
                        existing.getId(),
                        now,
                        uploaderId
                );
                deleteChunkRows(uploadId);
                return new FinalizationResult(
                        FinalizationOutcome.REUSED_EXISTING,
                        existing.getId()
                );
            }
            if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                updateTaskFailedConditionally(uploadId, claimVersion, now, uploaderId);
                deleteChunkRows(uploadId);
                return new FinalizationResult(
                        FinalizationOutcome.CONFLICT,
                        existing.getId()
                );
            }

            // 恢复本人软删除 file 时同时要求 deleted=1 和原 version，避免与并发恢复/删除冲突。
            int restored = restoreDeletedFile(
                    existing,
                    task,
                    finalPath,
                    sha256,
                    now
            );
            if (restored != 1) {
                throw new ResolutionRetryException();
            }
            updateTaskCompletedConditionally(
                    uploadId,
                    claimVersion,
                    existing.getId(),
                    now,
                    uploaderId
            );
            deleteChunkRows(uploadId);
            return new FinalizationResult(
                    FinalizationOutcome.RESTORED,
                    existing.getId()
            );
        }

        // 内容首次入库：先插入 file，再由带认领条件的 UPDATE 认领完成；若后一步失败，事务回滚，
        // 新插入的 file 行也会消失，不会留下无任务的孤儿元数据。
        FileDO file = new FileDO();
        file.setOriginalName(task.getFileName());
        file.setMimeType(StorageFileNames.detectMimeType(task.getFileName()));
        file.setFileSize(task.getTotalSize());
        file.setStorageType(storageService.type());
        file.setStoragePath(finalPath);
        file.setSha256(sha256);
        file.setUploaderId(uploaderId);
        file.setCreatedAt(now);
        file.setCreatedBy(uploaderId);
        file.setUpdatedAt(now);
        file.setUpdatedBy(uploaderId);
        file.setDeleted(0);
        file.setVersion(0);
        fileMapper.insert(file);

        updateTaskCompletedConditionally(
                uploadId,
                claimVersion,
                file.getId(),
                now,
                uploaderId
        );
        deleteChunkRows(uploadId);
        return new FinalizationResult(FinalizationOutcome.CREATED, file.getId());
    }

    /**
     * 条件恢复本人已逻辑删除的 file 行。
     *
     * <p>必须同时匹配 id、uploaderId、deleted=1 和旧 version；更新时显式把 deletedAt 置 NULL，
     * 覆盖为本次合并的唯一最终路径并递增版本。返回 0 表示发生并发变化，调用方会启动新事务重查。</p>
     */
    private int restoreDeletedFile(
            FileDO existing,
            UploadTaskDO task,
            String finalPath,
            String sha256,
            LocalDateTime now
    ) {
        return fileMapper.update(
                null,
                Wrappers.<FileDO>lambdaUpdate()
                        .eq(FileDO::getId, existing.getId())
                        .eq(FileDO::getUploaderId, task.getUploaderId())
                        .eq(FileDO::getDeleted, 1)
                        .eq(FileDO::getVersion, existing.getVersion())
                        .set(FileDO::getOriginalName, task.getFileName())
                        .set(FileDO::getMimeType, StorageFileNames.detectMimeType(task.getFileName()))
                        .set(FileDO::getFileSize, task.getTotalSize())
                        .set(FileDO::getStorageType, storageService.type())
                        .set(FileDO::getStoragePath, finalPath)
                        .set(FileDO::getSha256, sha256)
                        .set(FileDO::getUploaderId, task.getUploaderId())
                        .set(FileDO::getUpdatedAt, now)
                        .set(FileDO::getUpdatedBy, task.getUploaderId())
                        .set(FileDO::getDeleted, 0)
                        .set(FileDO::getDeletedAt, null)
                        .set(FileDO::getVersion, nextVersion(existing.getVersion()))
        );
    }

    /**
     * 条件把任务从 MERGING 提交为 COMPLETED。
     *
     * <p>WHERE 中的 claimVersion 是最终安全闸门：只有仍持有认领的进程才能写 fileId 并推进版本。
     * 更新 0 行直接抛 ClaimLostException，触发整个最终事务回滚，因此不能留下 file 行或错误状态。</p>
     */
    private void updateTaskCompletedConditionally(
            Long uploadId,
            int claimVersion,
            Long fileId,
            LocalDateTime now,
            Long uploaderId
    ) {
        int updated = uploadTaskMapper.update(
                null,
                Wrappers.<UploadTaskDO>lambdaUpdate()
                        .eq(UploadTaskDO::getId, uploadId)
                        .eq(UploadTaskDO::getStatus, STATUS_MERGING)
                        .eq(UploadTaskDO::getVersion, claimVersion)
                        .eq(UploadTaskDO::getDeleted, 0)
                        .set(UploadTaskDO::getStatus, STATUS_DONE)
                        .set(UploadTaskDO::getFileId, fileId)
                        .set(UploadTaskDO::getVersion, claimVersion + 1)
                        .set(UploadTaskDO::getUpdatedAt, now)
                        .set(UploadTaskDO::getUpdatedBy, uploaderId)
        );
        if (updated != 1) {
            throw new ClaimLostException();
        }
    }

    /**
     * 条件把任务从 MERGING 标为 FAILED，适用于跨用户内容冲突等不可恢复结果。
     *
     * <p>同样要求 claimVersion 不变；若认领已失效则抛 ClaimLostException，让最终事务回滚，
     * 不修改可能已经被新合并进程接管的任务。</p>
     */
    private void updateTaskFailedConditionally(
            Long uploadId,
            int claimVersion,
            LocalDateTime now,
            Long uploaderId
    ) {
        int updated = uploadTaskMapper.update(
                null,
                Wrappers.<UploadTaskDO>lambdaUpdate()
                        .eq(UploadTaskDO::getId, uploadId)
                        .eq(UploadTaskDO::getStatus, STATUS_MERGING)
                        .eq(UploadTaskDO::getVersion, claimVersion)
                        .eq(UploadTaskDO::getDeleted, 0)
                        .set(UploadTaskDO::getStatus, STATUS_FAILED)
                        .set(UploadTaskDO::getVersion, claimVersion + 1)
                        .set(UploadTaskDO::getUpdatedAt, now)
                        .set(UploadTaskDO::getUpdatedBy, uploaderId)
        );
        if (updated != 1) {
            throw new ClaimLostException();
        }
    }

    /**
     * 合并阶段出现可重试 I/O 或校验异常时，把仍由本进程持有的 MERGING 恢复为 UPLOADING。
     *
     * <p>条件包含 status、claimVersion、deleted，成功后 version 再 +1，使旧进程所有后续条件更新
     * 全部失效。返回 false 表示认领已经被超时回收/新进程接管，调用方只能清理自己的最终对象。</p>
     */
    private boolean resetMergingToUploading(Long uploadId, int claimVersion) {
        Boolean updated = transactionTemplate.execute(status -> {
            int rows = uploadTaskMapper.update(
                    null,
                    Wrappers.<UploadTaskDO>lambdaUpdate()
                            .eq(UploadTaskDO::getId, uploadId)
                            .eq(UploadTaskDO::getStatus, STATUS_MERGING)
                            .eq(UploadTaskDO::getVersion, claimVersion)
                            .eq(UploadTaskDO::getDeleted, 0)
                            .set(UploadTaskDO::getStatus, STATUS_UPLOADING)
                            .set(UploadTaskDO::getVersion, claimVersion + 1)
                            .set(UploadTaskDO::getUpdatedAt, now())
            );
            return rows == 1;
        });
        return Boolean.TRUE.equals(updated);
    }

    /**
     * 在仍持有 claim 的前提下，把任务置 FAILED 并删除分片数据库记录。
     *
     * <p>先锁任务再调用条件失败更新，确保“确认 claim 有效”和“状态更新”不会被并发恢复插入；
     * 事务返回 false 时调用方不能清理分片物理对象，因为新合并进程可能正在使用这些分片。</p>
     */
    private boolean markMergingFailedAndDeleteChunkRows(Long uploadId, int claimVersion) {
        Boolean updated = transactionTemplate.execute(status -> {
            UploadTaskDO locked = uploadTaskMapper.selectByIdForUpdate(uploadId);
            if (!claimStillValid(locked, claimVersion)) {
                return false;
            }
            updateTaskFailedConditionally(
                    uploadId,
                    claimVersion,
                    now(),
                    locked.getUploaderId()
            );
            deleteChunkRows(uploadId);
            return true;
        });
        return Boolean.TRUE.equals(updated);
    }

    /**
     * 回收超过 MERGE_STALE_AFTER 没有任何实际进展的 MERGING 任务。
     *
     * <p>事务内重新锁任务并同时核对 stale、expectedVersion、status=MERGING 和 deleted=0；
     * 条件更新回 UPLOADING 并把 version +1。旧合并进程即使随后恢复，心跳和最终提交都会因为
     * claimVersion 不匹配而失败。多个 progress/merge 同时发现 stale 时只有最先拿到行锁的请求成功，
     * 其余返回 false 后由调用方重新读取最新状态。</p>
     */
    private boolean recoverStaleMerging(Long uploadId, Integer expectedVersion, LocalDateTime now) {
        Boolean recovered = transactionTemplate.execute(status -> {
            UploadTaskDO task = uploadTaskMapper.selectByIdForUpdate(uploadId);
            if (task == null || !isMergingStale(task, now) || isDeletedTask(task)) {
                return false;
            }
            if (!Objects.equals(task.getVersion(), expectedVersion)) {
                return false;
            }
            int rows = uploadTaskMapper.update(
                    null,
                    Wrappers.<UploadTaskDO>lambdaUpdate()
                            .eq(UploadTaskDO::getId, uploadId)
                            .eq(UploadTaskDO::getStatus, STATUS_MERGING)
                            .eq(UploadTaskDO::getVersion, expectedVersion)
                            .eq(UploadTaskDO::getDeleted, 0)
                            .set(UploadTaskDO::getStatus, STATUS_UPLOADING)
                            .set(UploadTaskDO::getVersion, nextVersion(expectedVersion))
                            .set(UploadTaskDO::getUpdatedAt, now)
            );
            return rows == 1;
        });
        return Boolean.TRUE.equals(recovered);
    }

    /**
     * 查找相同摘要且相同存储类型的既有文件，故意不过滤 deleted。
     *
     * <p>上传初始化和最终提交都需要看到软删除记录，才能区分本人可恢复、他人不可见冲突和
     * 真正首次创建。file.sha256 在相同 storage_type 内唯一，因此最多返回一条。</p>
     */
    private FileDO findFileByContent(String sha256) {
        List<FileDO> rows = fileMapper.selectList(
                Wrappers.<FileDO>lambdaQuery()
                        .eq(FileDO::getSha256, sha256)
                        .eq(FileDO::getStorageType, storageService.type())
                        .orderByAsc(FileDO::getId)
                        .last("limit 1")
        );
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 读取当前有效分片并按 chunkIndex 升序返回。
     *
     * <p>进度和合并都以分片表 status=1 为准；排序在内存中再次执行，防止数据库返回顺序变化
     * 导致合并字节顺序错误。返回值只读使用，调用方不得修改其中的 chunkPath。</p>
     */
    private List<FileChunkDO> activeChunks(Long uploadId) {
        List<FileChunkDO> chunks = fileChunkMapper.selectList(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
                        .eq(FileChunkDO::getStatus, 1)
                        .orderByAsc(FileChunkDO::getChunkIndex)
        );
        return chunks == null
                ? List.of()
                : chunks.stream()
                        .sorted(Comparator.comparing(FileChunkDO::getChunkIndex))
                        .toList();
    }

    /** 物理删除任务的全部分片记录；调用前必须确认最终事务成功或本进程仍持有有效认领。 */
    private void deleteChunkRows(Long uploadId) {
        fileChunkMapper.delete(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
    }

    /** 遍历一次性截取的分片快照清理物理对象；清理失败只 WARN，不重新打开数据库事务。 */
    private void cleanupChunkObjects(
            Long uploadId,
            List<FileChunkDO> chunks,
            String reason
    ) {
        for (FileChunkDO chunk : chunks) {
            cleanupStorageWithRetry(
                    chunk.getChunkPath(),
                    uploadId,
                    chunk.getChunkIndex(),
                    reason
            );
        }
    }

    /**
     * 按有限次数清理一个本次拥有的存储对象。
     *
     * <p>用于删除中已经替换掉的旧分片、合并失败产生的临时最终路径、取消后的分片等。
     * 目标路径必须是不可变的新路径，不能误传已被其他任务复用的对象。最多尝试三次并按 50ms、150ms、
     * 450ms 退避；仍失败只记录带 reason/uploadId/chunkIndex/path/traceId 的 WARN，不虚构后台清理任务。</p>
     */
    private void cleanupStorageWithRetry(
            String relativePath,
            Long uploadId,
            Integer chunkIndex,
            String reason
    ) {
        if (!StringUtils.hasText(relativePath)) {
            return;
        }
        long delayMillis = 50L;
        for (int attempt = 1; attempt <= STORAGE_CLEANUP_ATTEMPTS; attempt++) {
            try {
                storageService.delete(relativePath);
                return;
            } catch (RuntimeException exception) {
                if (attempt == STORAGE_CLEANUP_ATTEMPTS) {
                    log.warn(
                            "存储对象清理失败：reason={}, uploadId={}, chunkIndex={}, path={}, traceId={}, error={}",
                            reason,
                            uploadId,
                            chunkIndex,
                            relativePath,
                            currentTraceId(),
                            exception.getClass().getSimpleName()
                    );
                    return;
                }
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    log.warn(
                            "存储对象清理重试被中断：reason={}, uploadId={}, chunkIndex={}, path={}, traceId={}",
                            reason,
                            uploadId,
                            chunkIndex,
                            relativePath,
                            currentTraceId()
                    );
                    return;
                }
                delayMillis *= 3;
            }
        }
    }

    /**
     * 读取未删除且属于当前用户（或管理员/ALL）的任务。
     *
     * <p>非所有者与不存在统一返回 404，避免通过 uploadId 探测其他用户任务。该读取不持锁，
     * 仅适合进度和入口存在性检查；所有状态变更必须在事务中重新 SELECT FOR UPDATE。</p>
     */
    private UploadTaskDO requireTask(Long uploadId) {
        UploadTaskDO task = uploadId == null ? null : uploadTaskMapper.selectById(uploadId);
        if (task == null || isDeletedTask(task)) {
            throw notFound();
        }
        requireTaskOwner(task, currentUserProvider.requireUserId());
        return task;
    }

    /** 校验行锁内读出的任务非空、未删除且归属当前用户。 */
    private void requireLockedTask(UploadTaskDO task, Long currentUserId) {
        if (task == null || isDeletedTask(task)) {
            throw notFound();
        }
        requireTaskOwner(task, currentUserId);
    }

    /** 校验当前用户是任务所有者，或拥有 ADMIN 角色/ALL 数据范围。 */
    private void requireTaskOwner(UploadTaskDO task, Long currentUserId) {
        if (!Objects.equals(currentUserId, task.getUploaderId()) && !isAdminOrAllScope()) {
            log.warn(
                    "上传任务归属校验失败：uploadId={}, uploaderId={}, currentUserId={}",
                    task.getId(),
                    task.getUploaderId(),
                    currentUserId
            );
            throw notFound();
        }
    }

    /** 要求任务仍处于 UPLOADING；否则用 409 + 结构化 reason 返回当前状态。 */
    private void requireUploading(UploadTaskDO task) {
        if (!Objects.equals(task.getStatus(), STATUS_UPLOADING)) {
            throw new BizException(
                    409,
                    "当前任务不在上传中状态",
                    Map.of("reason", "upload-status-invalid", "status", statusName(task.getStatus()))
            );
        }
    }

    /**
     * 检查上传任务是否仍在有效期内。
     *
     * <p>比较基于注入 Clock 的业务时区时间；expireAt 为 null 的历史/特殊任务视为不过期。
     * 已过期任务不能继续写分片或合并，客户端需要重新初始化。</p>
     */
    private void requireNotExpired(UploadTaskDO task) {
        if (task.getExpireAt() != null && !task.getExpireAt().isAfter(now())) {
            throw new BizException(
                    409,
                    "上传任务已过期，请重新上传",
                    Map.of("reason", "upload-expired")
            );
        }
    }

    /**
     * 判断最终事务中的 task 是否仍代表当前合并认领。
     *
     * <p>三个条件缺一不可：未删除、status=MERGING、version 与 claimVersion 完全相等。
     * 一旦超时恢复或重新认领导致 version 变化，旧进程不再具有提交资格。</p>
     */
    private boolean claimStillValid(UploadTaskDO task, int claimVersion) {
        return task != null
                && !isDeletedTask(task)
                && Objects.equals(task.getStatus(), STATUS_MERGING)
                && Objects.equals(task.getVersion(), claimVersion);
    }

    /**
     * 判断 MERGING 任务是否已经失去实际进展。
     *
     * <p>updatedAt 为空视为 stale；否则只有 updatedAt 早于 now-10 分钟时才 stale。
     * 注意正常合并过程中实际读取/上传会定期刷新 updatedAt，不能依靠独立定时器无条件续租。</p>
     */
    private boolean isMergingStale(UploadTaskDO task, LocalDateTime now) {
        if (!isMerging(task)) {
            return false;
        }
        LocalDateTime cutoff = now.minus(MERGE_STALE_AFTER);
        return task.getUpdatedAt() == null || !task.getUpdatedAt().isAfter(cutoff);
    }

    /** 状态辅助判断；只读语义，不修改实体。 */
    private boolean isCompleted(UploadTaskDO task) {
        return Objects.equals(task.getStatus(), STATUS_DONE);
    }

    /** 判断任务是否已经被某个合并进程以 claimVersion 认领。 */
    private boolean isMerging(UploadTaskDO task) {
        return Objects.equals(task.getStatus(), STATUS_MERGING);
    }

    /** 显式判断文件软删除标志，供同内容秒传/恢复分支使用。 */
    private boolean isDeleted(FileDO file) {
        return Integer.valueOf(1).equals(file.getDeleted());
    }

    /** 判断任务是否已被取消/逻辑删除。 */
    private boolean isDeletedTask(UploadTaskDO task) {
        return Integer.valueOf(1).equals(task.getDeleted());
    }

    /**
     * 校验请求头声明的分片 SHA-256。
     *
     * <p>先验证 64 位十六进制格式，再与服务端对 body 重算的摘要做大小写无关比较。
     * 错误响应只返回分片序号和摘要，不含分片路径或原始内容。</p>
     */
    private void validateChunkSha256Header(
            Integer chunkIndex,
            String expectedSha256,
            String actualSha256
    ) {
        if (expectedSha256 == null || !expectedSha256.matches("[0-9a-fA-F]{64}")) {
            throw invalid("X-Chunk-SHA256 必须为 64 位十六进制字符串");
        }
        if (!actualSha256.equalsIgnoreCase(expectedSha256)) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("invalidChunks", List.of(chunkIndex));
            detail.put("reason", "chunk-sha256-mismatch");
            detail.put("expectedSha256", expectedSha256.toLowerCase());
            detail.put("actualSha256", actualSha256);
            throw new BizException(422, "分片校验失败，请重新上传该分片", detail);
        }
    }

    /**
     * 根据总分片数和有效分片集合计算缺失序号。
     *
     * <p>返回结果始终升序，即使分片表内容重复或乱序也不会影响客户端重传决策。</p>
     */
    private List<Integer> findMissingChunks(int totalChunks, List<FileChunkDO> chunks) {
        Set<Integer> received = new LinkedHashSet<>();
        for (FileChunkDO chunk : chunks) {
            received.add(chunk.getChunkIndex());
        }
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < totalChunks; i++) {
            if (!received.contains(i)) {
                missing.add(i);
            }
        }
        return missing;
    }

    /**
     * 合并前逐个重新读取分片对象并核对数据库记录的 SHA-256。
     *
     * <p>这一步把“数据库认为存在”与“存储实际内容仍正确”对齐，防止对象损坏或旧版本覆盖导致
     * 合并出错误文件。读取失败的分片也按 invalid 返回，不直接抛 500。</p>
     */
    private List<Integer> verifyChunkChecksums(List<FileChunkDO> chunks) {
        List<Integer> invalid = new ArrayList<>();
        for (FileChunkDO chunk : chunks) {
            if (!chunkChecksumMatches(chunk)) {
                invalid.add(chunk.getChunkIndex());
            }
        }
        return invalid;
    }

    /**
     * 计算单个已存分片对象的实际摘要。
     *
     * <p>使用 DigestInputStream 流式读取，避免把 20 MiB 以上内容再次加载到内存。
     * 缺失 path、打开失败或读取异常都视为校验不通过，由上层把该片列入 retryChunks。</p>
     */
    private boolean chunkChecksumMatches(FileChunkDO chunk) {
        if (chunk.getSha256() == null || chunk.getChunkPath() == null) {
            return false;
        }
        try (InputStream in = storageService.open(chunk.getChunkPath())) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream dis = new DigestInputStream(in, digest)) {
                byte[] buffer = new byte[8192];
                while (dis.read(buffer) != -1) {
                    // 摘要由 DigestInputStream 计算
                }
            }
            return toHex(digest.digest()).equalsIgnoreCase(chunk.getSha256());
        } catch (Exception exception) {
            log.warn(
                    "校验分片失败：uploadId={}, chunkIndex={}, error={}",
                    chunk.getUploadId(),
                    chunk.getChunkIndex(),
                    exception.getClass().getSimpleName()
            );
            return false;
        }
    }

    /**
     * 生成每次分片写入的唯一新路径。
     *
     * <p>路径包含 uploadId/chunkIndex/UUID.part，不包含原始文件名；同一个分片重传会生成不同路径，
     * 从而保证数据库事务失败时不会破坏旧有效分片。</p>
     */
    private String newChunkPath(Long uploadId, Integer chunkIndex) {
        return "chunks/" + uploadId + "/" + chunkIndex + "/" + UUID.randomUUID() + ".part";
    }

    /**
     * 生成合并阶段的唯一最终对象路径。
     *
     * <p>路径包含 uploadId、claimVersion 和随机 UUID，不包含原始扩展名/文件名。任务完成前
     * 该路径不会被 file.storage_path 引用；认领失效或最终事务失败时可按此路径安全删除。</p>
     */
    private String finalObjectPath(Long uploadId, int claimVersion) {
        return "files/" + uploadId + "/" + claimVersion + "/" + UUID.randomUUID();
    }

    /** 构造已完成的 EP-049 响应；fileId 一定来自最终事务验证过的真实 file 行。 */
    private UploadDtos.MergeResponse mergeCompleted(Long uploadId, Long fileId) {
        UploadDtos.MergeResponse response = new UploadDtos.MergeResponse();
        response.setUploadId(String.valueOf(uploadId));
        response.setFileId(String.valueOf(fileId));
        response.setStatus("COMPLETED");
        return response;
    }

    /** 将 StorageFileNames 的非法名称异常转换成统一的 400/10001 业务错误。 */
    private String requireSafeOriginalName(String fileName) {
        try {
            return StorageFileNames.requireSafeOriginalName(fileName);
        } catch (IllegalArgumentException exception) {
            throw invalid(exception.getMessage());
        }
    }

    /** 校验整文件 SHA-256 为 64 位十六进制并转小写，作为幂等指纹和合并比对值。 */
    private String requireFileSha256(String rawSha256) {
        if (rawSha256 == null || !rawSha256.matches("[0-9a-fA-F]{64}")) {
            throw invalid("sha256 必须为 64 位十六进制字符串");
        }
        return rawSha256.toLowerCase();
    }

    /** 对小分片字节数组直接计算 SHA-256；分片最大 20 MiB，不会造成不可控堆占用。 */
    private String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(data));
        } catch (Exception exception) {
            throw new IllegalStateException("计算摘要失败", exception);
        }
    }

    /** 将 32 字节摘要转换为统一的 64 位小写十六进制字符串。 */
    private String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    /** 使用注入时钟和上海业务时区获得当前时间，保证数据库时间与接口输出一致。 */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), TimeConfig.BUSINESS_ZONE);
    }

    /** 手动递增 version；null 按 0 处理，与数据库初始值保持一致。 */
    private int nextVersion(Integer version) {
        return (version == null ? 0 : version) + 1;
    }

    /**
     * 把数据库数字状态映射为对外状态文案。
     *
     * <p>未知或 null 状态统一视为 FAILED，避免把损坏状态暴露为内部数字或让客户端继续上传。</p>
     */
    private String statusName(Integer status) {
        if (status == null) {
            return "FAILED";
        }
        return switch (status) {
            case STATUS_UPLOADING -> "UPLOADING";
            case STATUS_MERGING -> "MERGING";
            case STATUS_DONE -> "COMPLETED";
            default -> "FAILED";
        };
    }

    /**
     * 校验并规范化幂等请求头。
     *
     * <p>必须为非空、去首尾空格后不超过 64 字符；不合法统一返回 400/10001。
     * 这里只做格式校验，真正的作用域隔离、指纹比较和结果复用由 IdempotencyService 负责。</p>
     */
    private String requireIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "缺少 Idempotency-Key 请求头");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "Idempotency-Key 必须为 1-" + MAX_IDEMPOTENCY_KEY_LENGTH + " 位非空字符串"
            );
        }
        return trimmed;
    }

    /** 幂等记录按当前用户隔离，防止不同用户使用相同 key 互相读取上传结果。 */
    private IdempotencyScope userScope(Long userId) {
        return new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(userId));
    }

    /** 执行必须返回结果的短事务；事务模板返回 null 视为编程错误并显式失败。 */
    private <T> T requiredTransaction(Supplier<T> action) {
        T result = transactionTemplate.execute(status -> action.get());
        if (result == null) {
            throw new IllegalStateException("事务未返回结果");
        }
        return result;
    }

    /** 仅 ADMIN 角色或 ALL 数据范围允许跨用户执行上传任务维护操作。 */
    private boolean isAdminOrAllScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            return false;
        }
        return principal.roleCodes().contains(ADMIN_ROLE) || principal.dataScopes().contains(SCOPE_ALL);
    }

    /** 统一 400/10001 参数错误。 */
    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 统一 404/40404：任务不存在、已取消或不属于当前用户时不泄露原因。 */
    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        );
    }

    /** 通用 409 上传状态变化，前端据此重新查 progress 后决定续传或重建任务。 */
    private BizException uploadStateChanged() {
        return new BizException(
                409,
                "上传状态已变化，请刷新后重试",
                Map.of("reason", "upload-state-changed")
        );
    }

    /** 409 内容冲突，表示相同 SHA-256 已属于其他用户或最终一致结果不可恢复。 */
    private BizException fileContentConflict() {
        return new BizException(
                409,
                FILE_CONFLICT_MESSAGE,
                Map.of("reason", "file-content-conflict")
        );
    }

    /** 日志关联用的 traceId；脱离 Web 线程时返回占位符。 */
    private String currentTraceId() {
        String traceId = TraceContext.currentTraceId();
        return traceId == null || traceId.isBlank() ? "-" : traceId;
    }

    /** 分片事务提交后的结果：响应和可安全清理的旧物理路径。 */
    private record ChunkTransactionResult(
            UploadDtos.ChunkResponse response,
            String oldPath
    ) {
    }

    /** 取消事务提交后的结果：数据库已删除、可在锁外清理的分片快照。 */
    private record AbortTransactionResult(List<FileChunkDO> chunks) {
    }

    /** 合并预检快照：task 用于认领版本，chunks 用于阶段 2 顺序读取。 */
    private record MergePreflight(
            UploadTaskDO task,
            List<FileChunkDO> chunks
    ) {
    }

    /** 合并认领凭证；由条件更新产生的新 version 在整次合并中保持不变。 */
    private record MergeClaim(int claimVersion) {
    }

    /** 最终事务的四种业务结果，决定调用方是否保留 finalPath。 */
    private enum FinalizationOutcome {
        CREATED,
        RESTORED,
        REUSED_EXISTING,
        CONFLICT
    }

    /** 最终事务返回的文件 ID 和结果类型。 */
    private record FinalizationResult(
            FinalizationOutcome outcome,
            Long fileId
    ) {
    }

    /** 心跳/最终条件更新发现认领失效时使用的控制流异常，不向调用方直接暴露。 */
    private static final class ClaimLostException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** 唯一键冲突重试信号；触发最终事务回滚，并在下一轮新事务重新读取。 */
    private static final class ResolutionRetryException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}

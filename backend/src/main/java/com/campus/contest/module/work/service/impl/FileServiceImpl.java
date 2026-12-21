package com.campus.contest.module.work.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.module.work.dto.FileUploadResult;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.service.FileService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.StorageFileNames;
import com.campus.contest.storage.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 小文件上传、内容去重与文件删除实现。
 *
 * <p>该实现刻意不使用“整个批次一个大事务”：批量上传中的每个文件各自存盘、各自在
 * {@link TransactionTemplate} 中解析元数据和唯一键冲突，单文件失败只影响当前结果，
 * 不会回滚已经成功的其他文件。</p>
 *
 * <p>内容寻址规则：同一存储类型 + SHA-256 只保留一条 file 元数据。本人未删除文件直接复用，
 * 本人已删除文件条件恢复原记录，他人同内容文件按冲突拒绝，防止不同用户通过秒传探测或复用对方文件。</p>
 */
@Slf4j
@Service
public class FileServiceImpl extends ServiceImpl<FileMapper, FileDO> implements FileService {

    /** 接口文档规定单次最多 20 个文件 */
    private static final int MAX_BATCH = 20;
    /** 并发唯一键冲突时允许重新查询/重做的新事务次数，避免极端竞争耗尽后泄露数据库异常。 */
    private static final int MAX_CONFLICT_RESOLUTION_ATTEMPTS = 5;
    /** 对用户统一使用的冲突文案，不包含唯一索引名或数据库错误细节。 */
    private static final String FILE_CONFLICT_MESSAGE =
            "文件内容与现有记录冲突，当前无法继续上传";

    /** 保存本次上传的物理对象；路径由存储实现生成，清理时也只使用服务端返回路径。 */
    private final StorageService storageService;
    /** 从安全上下文取得当前上传人 ID，避免信任客户端传入的 uploaderId。 */
    private final CurrentUserProvider currentUserProvider;
    /** 统计文件是否被作品版本引用，用于阻止删除仍在使用的对象。 */
    private final WorkFileMapper workFileMapper;
    /** 每个文件独立事务的编程式事务模板；刻意不使用方法级 @Transactional。 */
    private final TransactionTemplate transactionTemplate;
    /** 统一业务时钟，确保测试可控且时间按上海时区写入。 */
    private final Clock clock;

    /** 注入存储、当前用户、作品引用查询、事务模板和业务时钟，确保每个文件可按独立事务解析。 */
    public FileServiceImpl(
            StorageService storageService,
            CurrentUserProvider currentUserProvider,
            WorkFileMapper workFileMapper,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.storageService = storageService;
        this.currentUserProvider = currentUserProvider;
        this.workFileMapper = workFileMapper;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * 删除未被作品版本引用的文件。
     *
     * <p>流程：读取并校验可见性 -> 查 work_file 引用 -> 条件逻辑删除 file 行 -> 删除存储对象。
     * 数据库条件更新使用 deleted=0 防止双重删除竞态；如果物理删除失败会抛出业务异常，
     * 由上层明确报告清理失败。文件元数据保留为 deleted=1，同一上传人以后上传相同内容时可恢复。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteUnreferenced(Long fileId) {
        FileDO file = fileId == null ? null : getById(fileId);
        Long operatorId = currentUserProvider.requireUserId();
        if (file == null
                || Integer.valueOf(1).equals(file.getDeleted())
                || (!Objects.equals(operatorId, file.getUploaderId()) && !isAdminOrAllScope())) {
            throw notFound();
        }
        // 只要还有作品材料关系就不能删除；引用统计与逻辑删除处于同一数据库事务。
        if (workFileMapper.countByFileId(fileId) > 0) {
            throw new BizException(
                    ErrorCode.BUSINESS_CONFLICT.getCode(),
                    "文件已被作品版本引用，不能删除"
            );
        }
        LocalDateTime now = now();
        int updated = getBaseMapper().update(
                null,
                Wrappers.<FileDO>lambdaUpdate()
                        .eq(FileDO::getId, fileId)
                        .eq(FileDO::getDeleted, 0)
                        .set(FileDO::getDeleted, 1)
                        .set(FileDO::getDeletedAt, now)
                        .set(FileDO::getUpdatedAt, now)
                        .set(FileDO::getUpdatedBy, operatorId)
                        .set(FileDO::getVersion, nextVersion(file.getVersion()))
        );
        if (updated != 1) {
            // version/deleted 任一变化都说明有人并发删除或恢复，要求前端刷新后重试。
            throw conflict("文件状态已变化，请刷新后重试");
        }
        try {
            // 数据库逻辑删除已成功后再删物理对象；该调用是当前事务中的幂等清理尝试。
            storageService.delete(file.getStoragePath());
        } catch (Exception exception) {
            throw new BizException(
                    ErrorCode.INTERNAL_ERROR.getCode(),
                    "文件存储清理失败"
            );
        }
    }

    /**
     * 批量上传入口。
     *
     * <p>循环内每个文件独立执行：基础校验 -> 整文件 SHA-256 -> 写入唯一物理路径 ->
     * 独立短事务解析/恢复/插入元数据 -> 失败清理本次路径。任何单文件异常都被转成该条
     * FileUploadResult 的受控错误，循环继续处理后续文件。</p>
     *
     * <p>purpose 仅用于日志记录和调用方语义区分，不作为文件路径的一部分，避免未校验值进入存储 key。</p>
     */
    @Override
    public List<FileUploadResult> batchUpload(List<MultipartFile> files, String purpose) {
        // 入口参数错误是批次级错误；空批次或数量超限直接拒绝，不创建任何文件。
        if (files == null || files.isEmpty()) {
            throw new BizException("请选择要上传的文件");
        }
        if (files.size() > MAX_BATCH) {
            throw new BizException("一次最多上传 " + MAX_BATCH + " 个文件");
        }
        log.info("批量上传开始：{} 个文件，用途={}", files.size(), purpose);
        Long uploaderId = currentUserProvider.requireUserId();
        LocalDateTime now = now();

        List<FileUploadResult> results = new ArrayList<>(files.size());
        for (MultipartFile file : files) {
            // 每个结果的字段独立初始化，确保请求中某个 MultipartFile 为 null 时仍能返回对应失败项。
            FileUploadResult result = new FileUploadResult();
            String originalName = file == null ? null : file.getOriginalFilename();
            result.setFileName(originalName == null ? "" : originalName);
            result.setSize(file == null ? 0L : file.getSize());
            String storedPath = null;
            try {
                if (file == null || file.isEmpty()) {
                    throw new BizException("文件为空");
                }
                String safeName = StorageFileNames.requireSafeOriginalName(originalName);
                String sha256 = sha256(file);
                // 先写唯一路径再做数据库判断：即使数据库事务失败，也不会覆盖已有对象。
                storedPath = storageService.store(file);
                Resolution resolution = resolveWithRetry(
                        uploaderId,
                        safeName,
                        file.getSize(),
                        sha256,
                        storedPath,
                        now
                );
                if (resolution.outcome() == ResolutionOutcome.REUSED_EXISTING) {
                    // 秒传复用已有对象时，本次为检测内容而暂存的新对象必须清理。
                    cleanupStagedObject(storedPath);
                }
                result.setFileId(String.valueOf(resolution.fileId()));
                result.setPath(resolution.storagePath());
                result.setSuccess(true);
                result.setDuplicated(resolution.outcome() == ResolutionOutcome.REUSED_EXISTING);
            } catch (FileConflictException exception) {
                // 冲突只影响当前文件；清理本次唯一对象，不修改已有记录。
                cleanupStagedObject(storedPath);
                result.setSuccess(false);
                result.setError(FILE_CONFLICT_MESSAGE);
            } catch (Exception exception) {
                // 记录脱敏后的文件名和 traceId，便于服务端日志定位；返回文案不暴露异常细节。
                cleanupStagedObject(storedPath);
                log.warn(
                        "文件上传失败：name={}, traceId={}, error={}",
                        originalName,
                        currentTraceId(),
                        exception.getClass().getSimpleName()
                );
                result.setSuccess(false);
                result.setError(userMessage(exception));
            }
            results.add(result);
        }
        return results;
    }

    /**
     * 在独立新事务中解决并发唯一键冲突。
     *
     * <p>并发同内容上传可能同时查询不到记录并尝试 insert，数据库唯一约束会拒绝其中一方。
     * 此时当前事务已回滚，下一轮必须开启全新事务重新查询，才能看到赢家已经提交的 file 行；
     * 不能在同一事务的旧快照上重试。重试耗尽后仍返回统一的内容冲突错误。</p>
     */
    private Resolution resolveWithRetry(
            Long uploaderId,
            String originalName,
            long fileSize,
            String sha256,
            String storedPath,
            LocalDateTime now
    ) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt < MAX_CONFLICT_RESOLUTION_ATTEMPTS; attempt++) {
            try {
                return requiredTransaction(() -> resolveSingleFile(
                        uploaderId,
                        originalName,
                        fileSize,
                        sha256,
                        storedPath,
                        now
                ));
            } catch (ResolutionRetryException | DataIntegrityViolationException exception) {
                // 唯一键冲突或条件恢复未命中均视为可重试竞争；异常只在内存中保存，不返回前端。
                lastFailure = exception;
            }
        }
        log.warn(
                "批量上传并发冲突重试耗尽：attempts={}, error={}, traceId={}",
                MAX_CONFLICT_RESOLUTION_ATTEMPTS,
                lastFailure == null ? "UNKNOWN" : lastFailure.getClass().getSimpleName(),
                currentTraceId()
        );
        // 极端并发下也返回统一受控冲突，不把数据库唯一键异常文案暴露给用户。
        throw new FileConflictException();
    }

    /**
     * 单个文件在一次事务中的解析逻辑。
     *
     * <p>三种结果：</p>
     * <ol>
     *   <li>CREATED：首次出现该内容，插入 file 行；</li>
     *   <li>RESTORED：本人之前删除过同内容文件，条件恢复原行并指向本次新路径；</li>
     *   <li>REUSED_EXISTING：本人有效文件已存在，直接复用原 file ID，调用方删除本次暂存对象。</li>
     * </ol>
     *
     * <p>如果同内容属于其他用户，不论原文件是否删除都返回 FileConflictException，
     * 避免跨用户暴露文件存在性。</p>
     */
    private Resolution resolveSingleFile(
            Long uploaderId,
            String originalName,
            long fileSize,
            String sha256,
            String storedPath,
            LocalDateTime now
    ) {
        FileDO existing = findFileByContent(sha256);
        if (existing != null) {
            if (!isDeleted(existing)) {
                if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                    throw new FileConflictException();
                }
                return new Resolution(
                        ResolutionOutcome.REUSED_EXISTING,
                        existing.getId(),
                        existing.getStoragePath()
                );
            }
            if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                throw new FileConflictException();
            }
            // 仅本人可恢复软删除记录；WHERE 同时校验 deleted=1 和 version，挡住并发恢复。
            int restored = getBaseMapper().update(
                    null,
                    Wrappers.<FileDO>lambdaUpdate()
                            .eq(FileDO::getId, existing.getId())
                            .eq(FileDO::getUploaderId, uploaderId)
                            .eq(FileDO::getDeleted, 1)
                            .eq(FileDO::getVersion, existing.getVersion())
                            .set(FileDO::getOriginalName, originalName)
                            .set(FileDO::getMimeType, detectMimeType(originalName))
                            .set(FileDO::getFileSize, fileSize)
                            .set(FileDO::getStorageType, storageService.type())
                            .set(FileDO::getStoragePath, storedPath)
                            .set(FileDO::getSha256, sha256)
                            .set(FileDO::getUploaderId, uploaderId)
                            .set(FileDO::getUpdatedAt, now)
                            .set(FileDO::getUpdatedBy, uploaderId)
                            .set(FileDO::getDeleted, 0)
                            .set(FileDO::getDeletedAt, null)
                            .set(FileDO::getVersion, nextVersion(existing.getVersion()))
            );
            if (restored != 1) {
                throw new ResolutionRetryException();
            }
            return new Resolution(
                    ResolutionOutcome.RESTORED,
                    existing.getId(),
                    storedPath
            );
        }

        // 首次创建：先落业务元数据，物理对象已在事务外写入 storedPath。
        FileDO entity = new FileDO();
        entity.setOriginalName(originalName);
        entity.setMimeType(detectMimeType(originalName));
        entity.setFileSize(fileSize);
        entity.setStorageType(storageService.type());
        entity.setStoragePath(storedPath);
        entity.setSha256(sha256);
        entity.setUploaderId(uploaderId);
        entity.setCreatedAt(now);
        entity.setCreatedBy(uploaderId);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(uploaderId);
        entity.setDeleted(0);
        entity.setVersion(0);
        getBaseMapper().insert(entity);
        return new Resolution(
                ResolutionOutcome.CREATED,
                entity.getId(),
                storedPath
        );
    }

    /**
     * 按内容摘要和存储类型查找已有记录，故意包含 deleted=1。
     *
     * <p>文件表不使用 MyBatis-Plus @TableLogic，因此这里能同时看到有效和软删除文件；
     * 后续由调用方根据归属和 deleted 决定复用、恢复还是冲突。</p>
     */
    private FileDO findFileByContent(String sha256) {
        List<FileDO> rows = getBaseMapper().selectList(
                Wrappers.<FileDO>lambdaQuery()
                        .eq(FileDO::getSha256, sha256)
                        .eq(FileDO::getStorageType, storageService.type())
                        .orderByAsc(FileDO::getId)
                        .last("limit 1")
        );
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 对 MultipartFile 内容流式计算 SHA-256。
     *
     * <p>使用 8 KiB buffer 和 DigestInputStream，避免一次性把文件读入堆内存。</p>
     */
    private String sha256(MultipartFile file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = file.getInputStream();
             DigestInputStream dis = new DigestInputStream(in, digest)) {
            byte[] buffer = new byte[8192];
            while (dis.read(buffer) != -1) {
                // 摘要由 DigestInputStream 计算
            }
        }
        StringBuilder builder = new StringBuilder();
        for (byte value : digest.digest()) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    /** 返回服务端按安全扩展名推导的 MIME；无法识别时允许为空。 */
    private String detectMimeType(String originalName) {
        String detected = StorageFileNames.detectMimeType(originalName);
        return detected;
    }

    /**
     * 仅清理本次请求写入的暂存对象。
     *
     * <p>最多尝试 3 次，退避间隔 50ms/150ms/450ms；最终失败只记 WARN，不把已经返回给用户的
     * 单文件结果改写成未知异常。清理的目标必须是本次新路径，绝不能清理已有 file 行引用的旧对象。</p>
     */
    private void cleanupStagedObject(String storedPath) {
        if (storedPath == null) {
            return;
        }
        long delay = 50L;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                storageService.delete(storedPath);
                return;
            } catch (RuntimeException exception) {
                if (attempt == 3) {
                    log.warn(
                            "批量上传暂存对象清理失败：path={}, traceId={}, error={}",
                            storedPath,
                            currentTraceId(),
                            exception.getClass().getSimpleName()
                    );
                    return;
                }
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                delay *= 3;
            }
        }
    }

    /** 执行由 TransactionTemplate 创建的短事务，并断言回调返回非空结果。 */
    private <T> T requiredTransaction(Supplier<T> action) {
        T result = transactionTemplate.execute(status -> action.get());
        if (result == null) {
            throw new IllegalStateException("事务未返回结果");
        }
        return result;
    }

    /** 判断当前调用是否具备 ADMIN 角色或 ALL 数据范围，用于文件维护性删除。 */
    private boolean isAdminOrAllScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            return false;
        }
        return principal.roleCodes().contains("ADMIN")
                || principal.dataScopes().contains("ALL");
    }

    /** 统一使用注入时钟与上海业务时区，避免跨时区服务器导致审计时间漂移。 */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), TimeConfig.BUSINESS_ZONE);
    }

    /** 文件恢复/删除时手动递增乐观锁版本；空值按 0 处理。 */
    private int nextVersion(Integer version) {
        return (version == null ? 0 : version) + 1;
    }

    /** file 表没有 @TableLogic，需在业务判断中显式识别软删除。 */
    private boolean isDeleted(FileDO file) {
        return Integer.valueOf(1).equals(file.getDeleted());
    }

    /**
     * 把异常转换为单文件结果文案。
     *
     * <p>仅 BizException 是面向调用方的受控业务错误；数据库、存储和其他底层异常统一隐藏为
     * “文件上传失败”，避免唯一键、类名或路径泄露。</p>
     */
    private String userMessage(Exception exception) {
        if (exception instanceof BizException) {
            return exception.getMessage();
        }
        return "文件上传失败";
    }

    /** 构造 409 业务冲突，供删除状态变化时使用。 */
    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    /** 构造统一 404，不区分不存在、已删除和无权限。 */
    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "资源不存在或对当前用户不可见"
        );
    }

    /** traceId 为空时返回占位符，保证结构化日志字段始终存在。 */
    private String currentTraceId() {
        String traceId = TraceContext.currentTraceId();
        return traceId == null || traceId.isBlank() ? "-" : traceId;
    }

    /** 单文件解析的事务结果类型。 */
    private enum ResolutionOutcome {
        CREATED,
        RESTORED,
        REUSED_EXISTING
    }

    /** 事务返回的内部解析结果，不对应网络 DTO。 */
    private record Resolution(
            ResolutionOutcome outcome,
            Long fileId,
            String storagePath
    ) {
    }

    /** 条件恢复未命中时抛出的内部信号，驱动下一轮全新事务查询最新状态。 */
    private static final class ResolutionRetryException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** 同内容跨用户或重试耗尽的内部冲突信号，最终统一映射为受控错误文案。 */
    private static final class FileConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}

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
 * 分片上传实现。
 *
 * <p>分片写入使用 upload_task 行锁和唯一新路径；合并在事务外执行 I/O，以
 * claimVersion 保护最终提交。数据库失败不会覆盖旧分片。</p>
 */
@Slf4j
@Service
public class UploadServiceImpl implements UploadService {

    private static final int DEFAULT_CHUNK_SIZE = 5 * 1024 * 1024;
    private static final int MIN_CHUNK_SIZE = 1024;
    private static final int MAX_CHUNK_SIZE = 20 * 1024 * 1024;
    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024 * 1024;

    private static final int STATUS_UPLOADING = 1;
    private static final int STATUS_MERGING = 2;
    private static final int STATUS_DONE = 3;
    private static final int STATUS_FAILED = 4;

    private static final String ADMIN_ROLE = "ADMIN";
    private static final String SCOPE_ALL = "ALL";
    private static final String OP_INIT = "UPLOAD_INIT";
    private static final String OP_MERGE = "UPLOAD_MERGE";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final Duration MERGE_LOCK_TTL = Duration.ofMinutes(5);
    private static final Duration MERGE_RENEW_INTERVAL = Duration.ofSeconds(60);
    private static final Duration MERGE_STALE_AFTER = Duration.ofMinutes(10);
    private static final long HEARTBEAT_INTERVAL_NANOS =
            Duration.ofSeconds(30).toNanos();
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;
    private static final int MAX_CONFLICT_RESOLUTION_ATTEMPTS = 2;
    private static final int STORAGE_CLEANUP_ATTEMPTS = 3;
    private static final String FILE_CONFLICT_MESSAGE =
            "文件内容与现有记录冲突，当前无法继续上传";

    private final UploadTaskMapper uploadTaskMapper;
    private final FileChunkMapper fileChunkMapper;
    private final FileMapper fileMapper;
    private final StorageService storageService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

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

    @Override
    public UploadDtos.InitResponse init(UploadDtos.InitRequest request, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        Long uploaderId = currentUserProvider.requireUserId();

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
            cleanupStorageWithRetry(newPath, uploadId, chunkIndex, "chunk-write-rollback");
            throw exception;
        }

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

    private UploadDtos.InitResponse doInit(UploadDtos.InitRequest request, Long uploaderId) {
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
            // 本人已删除的内容允许重新上传，合并时条件恢复原 file 行。
        }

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
        if (chunkIndex == null || chunkIndex < 0 || chunkIndex >= task.getTotalChunks()) {
            throw invalid("分片序号越界");
        }
        if (body.length > task.getChunkSize()) {
            throw invalid("分片大小超过限制");
        }
        validateChunkSha256Header(chunkIndex, expectedSha256, actualSha256);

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

    private AbortTransactionResult doAbort(Long uploadId, Long currentUserId) {
        UploadTaskDO task = uploadTaskMapper.selectByIdForUpdate(uploadId);
        requireLockedTask(task, currentUserId);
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
        List<FileChunkDO> chunks = fileChunkMapper.selectList(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
        fileChunkMapper.delete(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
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

    private UploadDtos.MergeResponse mergeOnce(
            Long uploadId,
            UploadDtos.MergeRequest request,
            Long currentUserId
    ) {
        MergePreflight preflight = prepareMerge(uploadId, request);
        if (isCompleted(preflight.task())) {
            if (preflight.task().getFileId() == null) {
                throw uploadStateChanged();
            }
            return mergeCompleted(uploadId, preflight.task().getFileId());
        }
        MergeClaim claim = claimMerge(
                preflight.task().getId(),
                preflight.task().getVersion()
        );
        String finalPath = finalObjectPath(uploadId, claim.claimVersion());

        String actualSha256;
        try {
            actualSha256 = mergeChunksToPath(
                    uploadId,
                    claim,
                    preflight.chunks(),
                    finalPath
            );
        } catch (ClaimLostException exception) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-claim-lost");
            throw uploadStateChanged();
        } catch (RuntimeException exception) {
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
            finalized = finalizeWithConflictRetry(
                    uploadId,
                    claim.claimVersion(),
                    finalPath,
                    actualSha256
            );
        } catch (ClaimLostException exception) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "merge-claim-lost");
            throw uploadStateChanged();
        } catch (RuntimeException exception) {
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

        if (finalized.outcome() == FinalizationOutcome.CONFLICT) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "file-content-conflict");
            cleanupChunkObjects(uploadId, preflight.chunks(), "file-content-conflict");
            throw fileContentConflict();
        }
        if (finalized.outcome() == FinalizationOutcome.REUSED_EXISTING) {
            cleanupStorageWithRetry(finalPath, uploadId, null, "duplicate-merged-object");
        }
        cleanupChunkObjects(uploadId, preflight.chunks(), "merge-completed");

        return mergeCompleted(uploadId, finalized.fileId());
    }

    private MergePreflight prepareMerge(Long uploadId, UploadDtos.MergeRequest request) {
        UploadTaskDO task = requireTask(uploadId);
        if (isCompleted(task) && task.getFileId() != null) {
            return new MergePreflight(task, List.of());
        }
        if (isMerging(task)) {
            LocalDateTime now = now();
            if (isMergingStale(task, now)) {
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

    private String mergeChunksToPath(
            Long uploadId,
            MergeClaim claim,
            List<FileChunkDO> chunks,
            String finalPath
    ) {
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
                for (FileChunkDO chunk : chunks) {
                    try (InputStream in = storageService.open(chunk.getChunkPath())) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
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
            ClaimLostException claimLost = findClaimLost(exception);
            if (claimLost != null) {
                throw claimLost;
            }
            throw new IllegalStateException("流式合并分片失败", exception);
        }
    }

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

        FileDO existing = findFileByContent(sha256);
        LocalDateTime now = now();
        Long uploaderId = task.getUploaderId();

        if (existing != null) {
            if (!isDeleted(existing)) {
                if (!Objects.equals(existing.getUploaderId(), uploaderId)) {
                    updateTaskFailedConditionally(uploadId, claimVersion, now, uploaderId);
                    deleteChunkRows(uploadId);
                    return new FinalizationResult(
                            FinalizationOutcome.CONFLICT,
                            existing.getId()
                    );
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

    private void deleteChunkRows(Long uploadId) {
        fileChunkMapper.delete(
                Wrappers.<FileChunkDO>lambdaQuery()
                        .eq(FileChunkDO::getUploadId, uploadId)
        );
    }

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

    private UploadTaskDO requireTask(Long uploadId) {
        UploadTaskDO task = uploadId == null ? null : uploadTaskMapper.selectById(uploadId);
        if (task == null || isDeletedTask(task)) {
            throw notFound();
        }
        requireTaskOwner(task, currentUserProvider.requireUserId());
        return task;
    }

    private void requireLockedTask(UploadTaskDO task, Long currentUserId) {
        if (task == null || isDeletedTask(task)) {
            throw notFound();
        }
        requireTaskOwner(task, currentUserId);
    }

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

    private void requireUploading(UploadTaskDO task) {
        if (!Objects.equals(task.getStatus(), STATUS_UPLOADING)) {
            throw new BizException(
                    409,
                    "当前任务不在上传中状态",
                    Map.of("reason", "upload-status-invalid", "status", statusName(task.getStatus()))
            );
        }
    }

    private void requireNotExpired(UploadTaskDO task) {
        if (task.getExpireAt() != null && !task.getExpireAt().isAfter(now())) {
            throw new BizException(
                    409,
                    "上传任务已过期，请重新上传",
                    Map.of("reason", "upload-expired")
            );
        }
    }

    private boolean claimStillValid(UploadTaskDO task, int claimVersion) {
        return task != null
                && !isDeletedTask(task)
                && Objects.equals(task.getStatus(), STATUS_MERGING)
                && Objects.equals(task.getVersion(), claimVersion);
    }

    private boolean isMergingStale(UploadTaskDO task, LocalDateTime now) {
        if (!isMerging(task)) {
            return false;
        }
        LocalDateTime cutoff = now.minus(MERGE_STALE_AFTER);
        return task.getUpdatedAt() == null || !task.getUpdatedAt().isAfter(cutoff);
    }

    private boolean isCompleted(UploadTaskDO task) {
        return Objects.equals(task.getStatus(), STATUS_DONE);
    }

    private boolean isMerging(UploadTaskDO task) {
        return Objects.equals(task.getStatus(), STATUS_MERGING);
    }

    private boolean isDeleted(FileDO file) {
        return Integer.valueOf(1).equals(file.getDeleted());
    }

    private boolean isDeletedTask(UploadTaskDO task) {
        return Integer.valueOf(1).equals(task.getDeleted());
    }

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

    private List<Integer> verifyChunkChecksums(List<FileChunkDO> chunks) {
        List<Integer> invalid = new ArrayList<>();
        for (FileChunkDO chunk : chunks) {
            if (!chunkChecksumMatches(chunk)) {
                invalid.add(chunk.getChunkIndex());
            }
        }
        return invalid;
    }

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

    private String newChunkPath(Long uploadId, Integer chunkIndex) {
        return "chunks/" + uploadId + "/" + chunkIndex + "/" + UUID.randomUUID() + ".part";
    }

    private String finalObjectPath(Long uploadId, int claimVersion) {
        return "files/" + uploadId + "/" + claimVersion + "/" + UUID.randomUUID();
    }

    private UploadDtos.MergeResponse mergeCompleted(Long uploadId, Long fileId) {
        UploadDtos.MergeResponse response = new UploadDtos.MergeResponse();
        response.setUploadId(String.valueOf(uploadId));
        response.setFileId(String.valueOf(fileId));
        response.setStatus("COMPLETED");
        return response;
    }

    private String requireSafeOriginalName(String fileName) {
        try {
            return StorageFileNames.requireSafeOriginalName(fileName);
        } catch (IllegalArgumentException exception) {
            throw invalid(exception.getMessage());
        }
    }

    private String requireFileSha256(String rawSha256) {
        if (rawSha256 == null || !rawSha256.matches("[0-9a-fA-F]{64}")) {
            throw invalid("sha256 必须为 64 位十六进制字符串");
        }
        return rawSha256.toLowerCase();
    }

    private String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(data));
        } catch (Exception exception) {
            throw new IllegalStateException("计算摘要失败", exception);
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), TimeConfig.BUSINESS_ZONE);
    }

    private int nextVersion(Integer version) {
        return (version == null ? 0 : version) + 1;
    }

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

    private IdempotencyScope userScope(Long userId) {
        return new IdempotencyScope(IdempotencyScope.PrincipalType.USER, String.valueOf(userId));
    }

    private <T> T requiredTransaction(Supplier<T> action) {
        T result = transactionTemplate.execute(status -> action.get());
        if (result == null) {
            throw new IllegalStateException("事务未返回结果");
        }
        return result;
    }

    private boolean isAdminOrAllScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            return false;
        }
        return principal.roleCodes().contains(ADMIN_ROLE) || principal.dataScopes().contains(SCOPE_ALL);
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        );
    }

    private BizException uploadStateChanged() {
        return new BizException(
                409,
                "上传状态已变化，请刷新后重试",
                Map.of("reason", "upload-state-changed")
        );
    }

    private BizException fileContentConflict() {
        return new BizException(
                409,
                FILE_CONFLICT_MESSAGE,
                Map.of("reason", "file-content-conflict")
        );
    }

    private String currentTraceId() {
        String traceId = TraceContext.currentTraceId();
        return traceId == null || traceId.isBlank() ? "-" : traceId;
    }

    private record ChunkTransactionResult(
            UploadDtos.ChunkResponse response,
            String oldPath
    ) {
    }

    private record AbortTransactionResult(List<FileChunkDO> chunks) {
    }

    private record MergePreflight(
            UploadTaskDO task,
            List<FileChunkDO> chunks
    ) {
    }

    private record MergeClaim(int claimVersion) {
    }

    private enum FinalizationOutcome {
        CREATED,
        RESTORED,
        REUSED_EXISTING,
        CONFLICT
    }

    private record FinalizationResult(
            FinalizationOutcome outcome,
            Long fileId
    ) {
    }

    private static final class ClaimLostException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class ResolutionRetryException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}

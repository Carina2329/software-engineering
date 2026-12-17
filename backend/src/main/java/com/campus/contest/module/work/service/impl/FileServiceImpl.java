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

@Slf4j
@Service
public class FileServiceImpl extends ServiceImpl<FileMapper, FileDO> implements FileService {

    /** 接口文档规定单次最多 20 个文件 */
    private static final int MAX_BATCH = 20;
    private static final int MAX_CONFLICT_RESOLUTION_ATTEMPTS = 5;
    private static final String FILE_CONFLICT_MESSAGE =
            "文件内容与现有记录冲突，当前无法继续上传";

    private final StorageService storageService;
    private final CurrentUserProvider currentUserProvider;
    private final WorkFileMapper workFileMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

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
            throw conflict("文件状态已变化，请刷新后重试");
        }
        try {
            storageService.delete(file.getStoragePath());
        } catch (Exception exception) {
            throw new BizException(
                    ErrorCode.INTERNAL_ERROR.getCode(),
                    "文件存储清理失败"
            );
        }
    }

    @Override
    public List<FileUploadResult> batchUpload(List<MultipartFile> files, String purpose) {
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
                    cleanupStagedObject(storedPath);
                }
                result.setFileId(String.valueOf(resolution.fileId()));
                result.setPath(resolution.storagePath());
                result.setSuccess(true);
                result.setDuplicated(resolution.outcome() == ResolutionOutcome.REUSED_EXISTING);
            } catch (FileConflictException exception) {
                cleanupStagedObject(storedPath);
                result.setSuccess(false);
                result.setError(FILE_CONFLICT_MESSAGE);
            } catch (Exception exception) {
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

    private String detectMimeType(String originalName) {
        String detected = StorageFileNames.detectMimeType(originalName);
        return detected;
    }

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
        return principal.roleCodes().contains("ADMIN")
                || principal.dataScopes().contains("ALL");
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), TimeConfig.BUSINESS_ZONE);
    }

    private int nextVersion(Integer version) {
        return (version == null ? 0 : version) + 1;
    }

    private boolean isDeleted(FileDO file) {
        return Integer.valueOf(1).equals(file.getDeleted());
    }

    private String userMessage(Exception exception) {
        if (exception instanceof BizException) {
            return exception.getMessage();
        }
        return "文件上传失败";
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "资源不存在或对当前用户不可见"
        );
    }

    private String currentTraceId() {
        String traceId = TraceContext.currentTraceId();
        return traceId == null || traceId.isBlank() ? "-" : traceId;
    }

    private enum ResolutionOutcome {
        CREATED,
        RESTORED,
        REUSED_EXISTING
    }

    private record Resolution(
            ResolutionOutcome outcome,
            Long fileId,
            String storagePath
    ) {
    }

    private static final class ResolutionRetryException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class FileConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}

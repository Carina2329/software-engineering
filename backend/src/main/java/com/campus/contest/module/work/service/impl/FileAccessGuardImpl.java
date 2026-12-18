package com.campus.contest.module.work.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.mapper.FileAccessScopeMapper;
import com.campus.contest.module.work.service.FileAccessGuard;
import com.campus.contest.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 文件归属检查实现（EP-050 / EP-051）。
 *
 * OpenAPI 给 EP-050 标注的数据范围是 SELF / TEAM / GUIDED / ASSIGNED / ALL，判定顺序：
 * 1. 未认证 → 401；
 * 2. 文件只被 DRAFT 引用时，只有上传队长可以下载；管理员和 ALL 也不能绕过；
 * 3. SELF：当前用户就是上传人 → 允许；
 * 4. 无正式/撤回引用时，ALL 数据范围或 ADMIN 角色可以按原文件中心规则访问；
 * 5. 正式/撤回文件按赛事管理范围、TEAM、GUIDED、ASSIGNED 判断；
 * 6. 同一文件同时被正式版本和草稿引用时，以正式版本权限为准；
 * 7. 其他情况 → 404，不泄露文件是否存在，也不返回他人文件名。
 *
 * 只有当前用户确实拥有对应数据范围时才会去查库，避免多打一次 SQL 也避免越权。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FileAccessGuardImpl implements FileAccessGuard {

    private static final String ADMIN_ROLE = "ADMIN";
    private static final String SCOPE_ALL = "ALL";
    private static final String SCOPE_TEAM = "TEAM";
    private static final String SCOPE_GUIDED = "GUIDED";
    private static final String SCOPE_ASSIGNED = "ASSIGNED";
    private static final String ANONYMOUS_PREFIX = "盲评附件-";

    private final FileAccessScopeMapper fileAccessScopeMapper;
    private final ContestAuthorizationService contestAuthorizationService;

    @Override
    public String requireDownloadable(FileDO file) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound();
        }
        AuthenticatedUser current = currentUser();
        if (current == null || current.userId() == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED.getCode(), "未登录或令牌缺失");
        }
        Long userId = current.userId();
        long draftReferences = fileAccessScopeMapper.countDraftReferences(file.getId());
        long formalReferences = fileAccessScopeMapper.countFormalReferences(file.getId());
        if (draftReferences > 0 && formalReferences == 0) {
            if (Objects.equals(userId, file.getUploaderId())) {
                return originalName(file);
            }
            log.debug("草稿文件仅上传队长可下载：fileId={}, userId={}", file.getId(), userId);
            throw notFound();
        }
        if (Objects.equals(userId, file.getUploaderId())) {
            return originalName(file);
        }
        if (formalReferences == 0) {
            if (isAdminOrAll(current)) {
                return originalName(file);
            }
            throw notFound();
        }
        if (isAdminOrAll(current)) {
            return originalName(file);
        }
        if (canManageFormalWork(file.getId())) {
            return originalName(file);
        }
        if (hasScope(current, SCOPE_TEAM) && fileAccessScopeMapper.countTeamAccess(file.getId(), userId) > 0) {
            return originalName(file);
        }
        if (hasScope(current, SCOPE_GUIDED) && fileAccessScopeMapper.countGuidedAccess(file.getId(), userId) > 0) {
            return originalName(file);
        }
        if (hasScope(current, SCOPE_ASSIGNED)
                && fileAccessScopeMapper.countAssignedAccess(file.getId(), userId) > 0) {
            return anonymousName(file);
        }
        log.debug("文件数据范围校验未通过：fileId={}, userId={}, scopes={}",
                file.getId(), userId, current.dataScopes());
        throw notFound();
    }

    private String originalName(FileDO file) {
        String original = file.getOriginalName();
        return original == null || original.isBlank() ? "download" : original;
    }

    private String anonymousName(FileDO file) {
        String id = file.getId() == null ? "unknown" : String.valueOf(file.getId());
        return ANONYMOUS_PREFIX + id + extension(file.getMimeType());
    }

    private String extension(String mimeType) {
        if (mimeType == null) return ".bin";
        return switch (mimeType.toLowerCase()) {
            case "application/pdf" -> ".pdf";
            case "application/msword" -> ".doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> ".docx";
            case "application/vnd.ms-excel" -> ".xls";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> ".xlsx";
            case "application/vnd.ms-powerpoint" -> ".ppt";
            case "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> ".pptx";
            case "application/zip" -> ".zip";
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            case "text/plain" -> ".txt";
            default -> ".bin";
        };
    }

    private boolean isAdminOrAll(AuthenticatedUser current) {
        return current.roleCodes().contains(ADMIN_ROLE)
                || current.dataScopes().contains(SCOPE_ALL);
    }

    private boolean canManageFormalWork(Long fileId) {
        for (Long editionId : fileAccessScopeMapper.selectFormalEditionIds(fileId)) {
            try {
                contestAuthorizationService.requireEventManageable(editionId);
                return true;
            } catch (BizException exception) {
                if (!Integer.valueOf(ErrorCode.DATA_FORBIDDEN.getCode())
                        .equals(exception.getCode())) {
                    throw exception;
                }
            }
        }
        return false;
    }

    private boolean hasScope(AuthenticatedUser current, String scope) {
        // SELF 之外的范围都必须显式授予；没有任何范围时不做额外查询
        return !current.dataScopes().isEmpty() && current.dataScopes().contains(scope);
    }

    private AuthenticatedUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        if (authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "资源不存在或对当前用户不可见"
        );
    }
}

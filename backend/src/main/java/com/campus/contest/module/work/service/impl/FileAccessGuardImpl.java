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
 * 返回文件名时也做最小披露：普通合法访问保持原名，盲评评委则得到固定“盲评附件-ID.扩展名”，
 * 既不暴露真实文件名，也保留浏览器识别文件类型所需的安全扩展名。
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
    /** 用于对正式版本所属届次进行赛事管理范围校验，避免仅凭 ADMIN 角色跨届次越权。 */
    private final ContestAuthorizationService contestAuthorizationService;

    /**
     * 执行水平权限判断并返回本次下载可使用的文件名。
     *
     * <p>判断严格按“草稿隔离 -> 上传人 -> 无正式引用 -> 管理员/ALL -> 赛事管理范围 ->
     * TEAM/GUIDED/ASSIGNED”顺序执行。草稿文件特别先于管理员判断，确保草稿内容不会被
     * 管理员或其他队伍提前看到；任一失败统一使用 notFound，避免成为文件探测接口。</p>
     */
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
        // 草稿独占规则：只被草稿引用时，管理员和 ALL 也不能绕过上传队长。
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
        // 未被正式/撤回版本引用的普通文件沿用上传人/管理员访问规则。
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
        // TEAM/GUIDED/ASSIGNED 才需要额外的关联表查询，没有对应数据范围时直接跳过。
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

    /** 普通访问使用原始文件名；空值时提供稳定占位名，避免 Content-Disposition 异常。 */
    private String originalName(FileDO file) {
        String original = file.getOriginalName();
        return original == null || original.isBlank() ? "download" : original;
    }

    /** 盲评评委的下载名只包含文件 ID 和安全扩展名，不能暴露真实姓名/作品标题。 */
    private String anonymousName(FileDO file) {
        String id = file.getId() == null ? "unknown" : String.valueOf(file.getId());
        return ANONYMOUS_PREFIX + id + extension(file.getMimeType());
    }

    /**
     * 根据服务端保存的 MIME 推导匿名下载扩展名。
     *
     * <p>这里不使用原始文件名上的任意后缀，只从固定 MIME 映射中选择安全扩展名；未知 MIME
     * 统一回退 .bin，避免把恶意扩展名带进下载响应。</p>
     */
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

    /** ADMIN 角色或 ALL 数据范围可直接看到非草稿独占文件。 */
    private boolean isAdminOrAll(AuthenticatedUser current) {
        return current.roleCodes().contains(ADMIN_ROLE)
                || current.dataScopes().contains(SCOPE_ALL);
    }

    /**
     * 判断当前用户是否能管理该文件关联的任一正式届次。
     *
     * <p>只有 DATA_FORBIDDEN 表示“该届次不在管理范围”，继续检查下一个；其他业务异常
     * 说明查询本身或依赖服务失败，应立即返回，不能吞掉后误判为无权限。</p>
     */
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

    /** 范围判断前先确认用户数据范围非空，避免无范围身份产生无意义 SQL 查询。 */
    private boolean hasScope(AuthenticatedUser current, String scope) {
        // SELF 之外的范围都必须显式授予；没有任何范围时不做额外查询
        return !current.dataScopes().isEmpty() && current.dataScopes().contains(scope);
    }

    /** 只接受 Spring Security 中已认证的 AuthenticatedUser principal；匿名/字符串主体视为未认证。 */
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

    /** 统一不可见错误，业务码使用 40404 对应 HTTP 404。 */
    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "资源不存在或对当前用户不可见"
        );
    }
}

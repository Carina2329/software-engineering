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
 * 文件归属检查实现（对应接口 {@link FileAccessGuard}，EP-050 / EP-051）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 数据范围控制 → work 模块文件访问实现层。</li>
 *   <li>依赖：{@link FileAccessScopeMapper}（统计草稿/正式引用、TEAM/GUIDED/ASSIGNED 访问资格）、
 *       {@link ContestAuthorizationService}（判断是否可管理文件所属届次）。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>对外入口：{@link #requireDownloadable(FileDO)} —— 按固定顺序执行水平权限判断并返回下载文件名；</li>
 *         <li>文件名处理：{@link #originalName}（原名回退）、{@link #anonymousName}（盲评匿名名）、
 *             {@link #extension}（按 MIME 映射安全扩展名）；</li>
 *         <li>权限判断辅助：{@link #isAdminOrAll}、{@link #canManageFormalWork}、{@link #hasScope}、
 *             {@link #currentUser}；</li>
 *         <li>异常构造：{@link #notFound()}。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <p>OpenAPI 给 EP-050 标注的数据范围是 SELF / TEAM / GUIDED / ASSIGNED / ALL，判定顺序（短路优先级从高到低）：</p>
 * <ol>
 *   <li>文件为空或已逻辑删除 → 404；未认证 → 401；</li>
 *   <li>文件只被 DRAFT（status = 0）引用时，只有上传队长可以下载；管理员和 ALL 也不能绕过（草稿隔离优先于管理员）；</li>
 *   <li>SELF：当前用户就是上传人 → 允许（保留原名）；</li>
 *   <li>无正式/撤回引用时，ALL 数据范围或 ADMIN 角色可以按原文件中心规则访问；</li>
 *   <li>正式/撤回文件：管理员/ALL 直接允许，否则按赛事管理范围（ADMIN 也能管理文件所属届次）、
 *       TEAM、GUIDED、ASSIGNED 依次判断；</li>
 *   <li>同一文件同时被正式版本和草稿引用时，以正式版本权限为准（因为第 2 步只在 formal == 0 时生效）；</li>
 *   <li>其他情况 → 404，不泄露文件是否存在，也不返回他人文件名。</li>
 * </ol>
 *
 * <p>两点设计取舍：</p>
 * <ul>
 *   <li>只有当前用户确实拥有对应数据范围时才去查库，避免多打一次 SQL 也避免越权；</li>
 *   <li>返回文件名时做最小披露：普通合法访问保持原名；盲评评委得到固定「盲评附件-ID.扩展名」，
 *       不暴露真实文件名，同时保留浏览器识别文件类型所需的安全扩展名（扩展名只从 MIME 映射取，不用原始后缀）。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FileAccessGuardImpl implements FileAccessGuard {

    /** 管理员角色编码。 */
    private static final String ADMIN_ROLE = "ADMIN";
    /** 数据范围：ALL（全部数据）。 */
    private static final String SCOPE_ALL = "ALL";
    /** 数据范围：TEAM（本队数据）。 */
    private static final String SCOPE_TEAM = "TEAM";
    /** 数据范围：GUIDED（指导队伍数据）。 */
    private static final String SCOPE_GUIDED = "GUIDED";
    /** 数据范围：ASSIGNED（指派评审数据）。 */
    private static final String SCOPE_ASSIGNED = "ASSIGNED";
    /** 盲评匿名文件名前缀。 */
    private static final String ANONYMOUS_PREFIX = "盲评附件-";

    /** 文件访问范围查询 Mapper（只读 SQL）。 */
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
        // 第 0 步：文件不存在或已被逻辑删除 → 统一按 404 处理
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound();
        }
        // 取当前登录用户（Spring Security 上下文中的 AuthenticatedUser）
        AuthenticatedUser current = currentUser();
        // 未登录或用户 ID 为空 → 401，不进入后续越权判断
        if (current == null || current.userId() == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED.getCode(), "未登录或令牌缺失");
        }
        Long userId = current.userId();
        // 统计该文件被“草稿版本”和“正式/撤回版本”引用的次数，决定后续走哪条规则
        long draftReferences = fileAccessScopeMapper.countDraftReferences(file.getId());
        long formalReferences = fileAccessScopeMapper.countFormalReferences(file.getId());
        // 草稿独占规则：只被草稿引用时，管理员和 ALL 也不能绕过上传队长。
        if (draftReferences > 0 && formalReferences == 0) {
            // 上传人本人是唯一可下载者，返回原始文件名
            if (Objects.equals(userId, file.getUploaderId())) {
                return originalName(file);
            }
            // 其他任何人（含管理员）对草稿独占文件一律 404
            log.debug("草稿文件仅上传队长可下载：fileId={}, userId={}", file.getId(), userId);
            throw notFound();
        }
        // SELF 规则：当前用户就是上传人 → 允许访问，返回原文件名
        if (Objects.equals(userId, file.getUploaderId())) {
            return originalName(file);
        }
        // 未被正式/撤回版本引用的普通文件沿用上传人/管理员访问规则。
        if (formalReferences == 0) {
            // ALL 数据范围或 ADMIN 角色可直接访问
            if (isAdminOrAll(current)) {
                return originalName(file);
            }
            // 普通文件的其他用户无权访问
            throw notFound();
        }
        // 以下为“正式/撤回版本文件”分支：管理员或 ALL 数据范围直接允许
        if (isAdminOrAll(current)) {
            return originalName(file);
        }
        // 赛事管理范围：当前用户能管理该文件关联的某个正式届次 → 允许（原文件名）
        if (canManageFormalWork(file.getId())) {
            return originalName(file);
        }
        // TEAM/GUIDED/ASSIGNED 才需要额外的关联表查询，没有对应数据范围时直接跳过。
        // TEAM：拥有 TEAM 范围且是该作品版本所属队伍的有效在队成员 → 允许（原文件名）
        if (hasScope(current, SCOPE_TEAM) && fileAccessScopeMapper.countTeamAccess(file.getId(), userId) > 0) {
            return originalName(file);
        }
        // GUIDED：拥有 GUIDED 范围且是该作品所属队伍的指导教师 → 允许（原文件名）
        if (hasScope(current, SCOPE_GUIDED) && fileAccessScopeMapper.countGuidedAccess(file.getId(), userId) > 0) {
            return originalName(file);
        }
        // ASSIGNED：拥有 ASSIGNED 范围的指派评委 → 允许，但只能拿到匿名下载名（盲评不暴露文件名）
        if (hasScope(current, SCOPE_ASSIGNED)
                && fileAccessScopeMapper.countAssignedAccess(file.getId(), userId) > 0) {
            return anonymousName(file);
        }
        // 所有规则都未命中：记录调试日志并统一返回 404，避免泄露文件存在性
        log.debug("文件数据范围校验未通过：fileId={}, userId={}, scopes={}",
                file.getId(), userId, current.dataScopes());
        throw notFound();
    }

    /** 普通访问使用原始文件名；空值时提供稳定占位名，避免 Content-Disposition 异常。 */
    private String originalName(FileDO file) {
        // 取上传时的原始文件名
        String original = file.getOriginalName();
        // 空或纯空白时回退为 download，保证响应头始终有合法文件名
        return original == null || original.isBlank() ? "download" : original;
    }

    /** 盲评评委的下载名只包含文件 ID 和安全扩展名，不能暴露真实姓名/作品标题。 */
    private String anonymousName(FileDO file) {
        // 文件 ID 为空时用 unknown 兜底，Id 非空则转字符串参与命名
        String id = file.getId() == null ? "unknown" : String.valueOf(file.getId());
        // 拼接为「盲评附件-ID.扩展名」
        return ANONYMOUS_PREFIX + id + extension(file.getMimeType());
    }

    /**
     * 根据服务端保存的 MIME 推导匿名下载扩展名。
     *
     * <p>这里不使用原始文件名上的任意后缀，只从固定 MIME 映射中选择安全扩展名；未知 MIME
     * 统一回退 .bin，避免把恶意扩展名带进下载响应。</p>
     */
    private String extension(String mimeType) {
        // 没有 MIME 信息时统一回退 .bin
        if (mimeType == null) return ".bin";
        // 固定白名单映射：按小写 MIME 返回安全扩展名，未知类型走 default 的 .bin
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
        // 角色集合包含 ADMIN，或数据范围集合包含 ALL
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
        // 遍历文件关联的所有正式/撤回版本所属届次
        for (Long editionId : fileAccessScopeMapper.selectFormalEditionIds(fileId)) {
            try {
                // 对每个届次做赛事管理范围校验，通过即返回 true
                contestAuthorizationService.requireEventManageable(editionId);
                return true;
            } catch (BizException exception) {
                // 仅“数据范围不匹配”继续看下一个届次；其他异常（依赖故障等）原样上抛
                if (!Integer.valueOf(ErrorCode.DATA_FORBIDDEN.getCode())
                        .equals(exception.getCode())) {
                    throw exception;
                }
            }
        }
        // 所有届次都不在管理范围内 → 返回 false
        return false;
    }

    /** 范围判断前先确认用户数据范围非空，避免无范围身份产生无意义 SQL 查询。 */
    private boolean hasScope(AuthenticatedUser current, String scope) {
        // SELF 之外的范围都必须显式授予；没有任何范围时不做额外查询
        return !current.dataScopes().isEmpty() && current.dataScopes().contains(scope);
    }

    /** 只接受 Spring Security 中已认证的 AuthenticatedUser principal；匿名/字符串主体视为未认证。 */
    private AuthenticatedUser currentUser() {
        // 从安全上下文取认证对象
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // 认证对象为空或未认证 → 返回 null（调用方抛 401）
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        // 只有 principal 是本系统的 AuthenticatedUser 才有效，其他（如匿名用户字符串）返回 null
        if (authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    /** 统一不可见错误，业务码使用 40404 对应 HTTP 404。 */
    private BizException notFound() {
        // 统一错误提示，不区分“不存在”与“无权限”
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "资源不存在或对当前用户不可见"
        );
    }
}
package com.campus.contest.module.dashboard.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 数字大屏的统一访问校验服务。
 *
 * <p>同时校验功能权限与数据范围：先检查权限快照中是否包含
 * {@code dashboard:view}，再检查组织数据范围是否为 GLOBAL。仅校验角色或仅
 * 校验菜单都不能满足要求，因此这里把两项校验收敛到同一个入口。</p>
 *
 * <p>HTTP 接口（Controller 方法级注解之外）与 WebSocket 连接建立、广播前复核
 * 都复用本服务，保证不同入口的权限判定口径一致；每次调用都会重新加载权限
 * 快照和组织范围，确保权限变更后能及时生效。</p>
 */
@Service
@RequiredArgsConstructor
public class DashboardAccessService {

    /** 数字大屏查看功能权限编码。 */
    public static final String VIEW_PERMISSION = "dashboard:view";

    private final AuthorizationSnapshotService authorizationSnapshotService;
    private final OrganizationScopeService organizationScopeService;
    private final CurrentUserProvider currentUserProvider;

    /**
     * 校验当前登录用户是否具备数字大屏访问权限。
     *
     * <p>从安全上下文取出当前用户 ID 后委托 {@link #requireAccess(Long)} 校验。</p>
     */
    public void requireCurrentAccess() {
        // 从安全上下文获取当前登录用户 ID，再复用统一的访问校验逻辑。
        requireAccess(currentUserProvider.requireUserId());
    }

    /**
     * 校验指定用户是否具备数字大屏访问权限。
     *
     * <p>步骤：加载权限快照并检查 {@code dashboard:view} 权限，缺失则抛出
     * {@code FUNCTION_FORBIDDEN}；再加载组织范围并检查是否为 GLOBAL，非 GLOBAL
     * 则抛出 {@code DATA_FORBIDDEN}。两项校验均按用户实时数据判断，不依赖前端
     * 隐藏菜单或旧会话中的权限缓存。</p>
     */
    public void requireAccess(Long userId) {
        // 实时加载用户的权限快照，确保角色或权限变更后立即生效。
        AuthorizationSnapshot snapshot = authorizationSnapshotService.loadRequired(userId);
        // 权限快照为空或未包含 dashboard:view 时拒绝访问。
        if (snapshot.permissionCodes() == null
                || !snapshot.permissionCodes().contains(VIEW_PERMISSION)) {
            // 缺少数字大屏查看权限，返回功能权限不足业务异常。
            throw new BizException(
                    ErrorCode.FUNCTION_FORBIDDEN.getCode(),
                    "缺少数字大屏查看权限"
            );
        }
        // 即使拥有功能权限，也必须是 GLOBAL 范围管理员才能查看全平台统计数据。
        if (!organizationScopeService.loadRequired(userId).global()) {
            // 数据范围不是 GLOBAL，返回数据范围不足业务异常。
            throw new BizException(
                    ErrorCode.DATA_FORBIDDEN.getCode(),
                    "数字大屏仅对 GLOBAL 平台管理员开放"
            );
        }
    }
}

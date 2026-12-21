package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.entity.SysMenuDO;
import com.campus.contest.module.system.entity.SysRoleDO;
import com.campus.contest.module.system.entity.SysRoleMenuDO;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.entity.SysUserRoleDO;
import com.campus.contest.module.system.mapper.SysMenuMapper;
import com.campus.contest.module.system.mapper.SysRoleMapper;
import com.campus.contest.module.system.mapper.SysRoleMenuMapper;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.mapper.SysUserRoleMapper;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 授权快照实现（RBAC 权限 → 用户有效角色 / 权限码 / 数据范围的只读汇总）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：system 模块服务实现层；被认证登录（AuthLoginService / AuthTokenService 建会话时）、
 *       个人档案修改（ProfileServiceImpl 判定角色边界）、用户/角色变更后的会话撤销与续期链路调用。</li>
 *   <li>依赖的数据表（全部经 Mapper 只读查询）：
 *       sys_user（账号状态）→ sys_user_role（有效授权行）→ sys_role（角色编码/数据范围）
 *       → sys_role_menu（角色关联的菜单 ID）→ sys_menu（启用资源的 perms 权限码）。</li>
 *   <li>方法：{@link #loadRequired(Long)} 对外入口；{@link #mappedValues} 提取非空去重字符串集合；
 *       {@link #isEffective} 二次校验授权行是否在有效期内。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>账号校验</b>：userId 为空 / 用户不存在 / status≠1（启用）统一抛业务码 UNAUTHENTICATED 的 BizException，
 *       不区分“不存在”和“已停用”，避免账号枚举。</li>
 *   <li><b>有效授权行</b>：SQL 先按 status=1、validFrom 为空或 ≤ now、validTo 为空或 > now 过滤（@TableLogic 自动排除 deleted=1），
 *       取回后再用 isEffective 在内存中按同一口径复核，双保险避免无效/过期授权混入快照。</li>
 *   <li><b>角色聚合</b>：由授权行得到去重 roleId 集合（LinkedHashSet 保序）→ selectBatchIds 查 sys_role →
 *       roleCodes 与 dataScopes 分别去重；没有角色时返回空集合（不会 NPE、不查空 IN）。</li>
 *   <li><b>权限聚合</b>：roleId → sys_role_menu 得到 menuId 集合 → sys_menu 批量查询 → 只保留 status=1（RESOURCE_ENABLED）
 *       且 perms 非空白的权限码并去重；这就是后续写入会话、用于 @PreAuthorize hasAuthority 判断的权限集合。</li>
 *   <li><b>结果</b>：AuthorizationSnapshot{userId, username, status, roleCodes, permissionCodes, dataScopes}，
 *       是一次性只读快照；角色/授权变化后由业务侧撤销 Redis 会话以强制下一次请求重建快照。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class AuthorizationSnapshotServiceImpl implements AuthorizationSnapshotService {

    /** sys_user.status：1 = 启用（只有启用账号才能生成授权快照）。 */
    private static final int USER_ACTIVE = 1;
    /** sys_user_role.status：1 = 授权有效。 */
    private static final int ROLE_GRANT_ACTIVE = 1;
    /** deleted 字段：0 = 未删除。 */
    private static final int NOT_DELETED = 0;
    /** sys_menu.status：1 = 资源启用（停用资源的 perms 不计入权限集合）。 */
    private static final int RESOURCE_ENABLED = 1;

    /** sys_user 读取：账号存在性与启用状态、用户名。 */
    private final SysUserMapper userMapper;
    /** sys_role 读取：角色编码 role_code 与数据范围 data_scope。 */
    private final SysRoleMapper roleMapper;
    /** sys_user_role 读取：用户当前有效的角色授权行（含范围/有效期）。 */
    private final SysUserRoleMapper userRoleMapper;
    /** sys_menu 读取：资源 perms 权限码与启用状态。 */
    private final SysMenuMapper menuMapper;
    /** sys_role_menu 读取：角色 → 菜单 ID 关联。 */
    private final SysRoleMenuMapper roleMenuMapper;

    /**
     * 加载用户当前有效角色、权限和数据范围快照。
     * 实现步骤：① 查 sys_user 并校验启用 → ② 查有效 sys_user_role（SQL 过滤 + 内存 isEffective 复核）
     * → ③ 聚合 roleCodes / dataScopes → ④ 查 sys_role_menu 得到 menuId → ⑤ 查 sys_menu 取启用的 perms
     * → ⑥ 组装 AuthorizationSnapshot 返回。
     */
    @Override
    public AuthorizationSnapshot loadRequired(Long userId) {
        // ① 账号校验：不存在或非启用状态统一按认证失败处理
        SysUserDO user = userId == null ? null : userMapper.selectById(userId);
        if (user == null || !Objects.equals(USER_ACTIVE, user.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHENTICATED.getCode(), "账号或凭证不正确");
        }

        // ② 查询有效授权行：status=1，validFrom 为空或 <= now，validTo 为空或 > now
        LocalDateTime now = LocalDateTime.now();
        List<SysUserRoleDO> storedUserRoles = userRoleMapper.selectList(
                Wrappers.<SysUserRoleDO>lambdaQuery()
                        .eq(SysUserRoleDO::getUserId, userId)
                        .eq(SysUserRoleDO::getStatus, ROLE_GRANT_ACTIVE)
                        .and(validFrom -> validFrom.isNull(SysUserRoleDO::getValidFrom)
                                .or()
                                .le(SysUserRoleDO::getValidFrom, now))
                        .and(validTo -> validTo.isNull(SysUserRoleDO::getValidTo)
                                .or()
                                .gt(SysUserRoleDO::getValidTo, now))
        );
        // 内存中按同一有效期口径复核（防 SQL 与实体字段不一致），并提取 roleId 去重保序集合
        List<SysUserRoleDO> userRoles = storedUserRoles == null
                ? List.of()
                : storedUserRoles.stream()
                        .filter(roleGrant -> isEffective(roleGrant, now))
                        .toList();
        Set<Long> roleIds = userRoles.stream()
                .map(SysUserRoleDO::getRoleId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        // ③ 角色编码与数据范围（无角色时不执行 IN 查询）
        List<SysRoleDO> roles = roleIds.isEmpty() ? List.of() : roleMapper.selectBatchIds(roleIds);
        Set<String> roleCodes = mappedValues(roles, SysRoleDO::getRoleCode);
        Set<String> dataScopes = mappedValues(roles, SysRoleDO::getDataScope);

        // ④ 角色 → sys_role_menu → menuId 去重集合
        List<SysRoleMenuDO> roleMenus = roleIds.isEmpty()
                ? List.of()
                : roleMenuMapper.selectList(
                        Wrappers.<SysRoleMenuDO>lambdaQuery().in(SysRoleMenuDO::getRoleId, roleIds)
                );
        Set<Long> menuIds = roleMenus.stream()
                .map(SysRoleMenuDO::getMenuId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        // ⑤ 菜单 ID → sys_menu → 只取启用资源的非空 perms 权限码
        List<SysMenuDO> menus = menuIds.isEmpty() ? List.of() : menuMapper.selectBatchIds(menuIds);
        Set<String> permissions = menus.stream()
                .filter(menu -> Objects.equals(RESOURCE_ENABLED, menu.getStatus()))
                .map(SysMenuDO::getPerms)
                .filter(Objects::nonNull)
                .filter(perms -> !perms.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        // ⑥ 组装只读快照
        return new AuthorizationSnapshot(
                user.getId(),
                user.getUsername(),
                user.getStatus(),
                roleCodes,
                permissions,
                dataScopes
        );
    }

    /** 把对象集合投影为去重、保序的非空白字符串集合（用于 roleCodes / dataScopes）。 */
    private <T> Set<String> mappedValues(
            Collection<T> values,
            java.util.function.Function<T, String> mapper
    ) {
        return values.stream()
                .map(mapper)
                .filter(Objects::nonNull)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** 授权行有效性复核：status=1、未逻辑删除、validFrom 为空或不晚于 now、validTo 为空或晚于 now。 */
    private boolean isEffective(SysUserRoleDO roleGrant, LocalDateTime now) {
        return roleGrant != null
                && Objects.equals(ROLE_GRANT_ACTIVE, roleGrant.getStatus())
                && Objects.equals(NOT_DELETED, roleGrant.getDeleted())
                && (roleGrant.getValidFrom() == null || !roleGrant.getValidFrom().isAfter(now))
                && (roleGrant.getValidTo() == null || roleGrant.getValidTo().isAfter(now));
    }
}

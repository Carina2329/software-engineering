package com.campus.contest.module.system.service;

import com.campus.contest.module.system.dto.RoleCreateRequest;
import com.campus.contest.module.system.dto.RolePermissionUpdateRequest;
import com.campus.contest.module.system.dto.RoleUpdateRequest;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.RolePermissionVO;
import com.campus.contest.module.system.vo.RoleVO;
import com.campus.contest.module.system.vo.RoleVersionVO;

import java.util.List;

/**
 * 角色管理与角色授权服务接口（EP-073 ~ EP-078）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务接口，实现类为
 *       {@code com.campus.contest.module.system.service.impl.RoleServiceImpl}。</li>
 *   <li>方法结构：
 *       <ul>
 *         <li>查询：{@link #listRoles()}、{@link #getRolePermissions(Long)}</li>
 *         <li>写入：{@link #createRole}、{@link #updateRole}、{@link #replaceRolePermissions}</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>写操作统一采用「幂等键 + 领域校验 + 事务 + 审计 + 会话撤销」的实现链路；</li>
 *   <li>修改与授权通过 sys_role.version 乐观锁防并发覆盖；</li>
 *   <li>角色权限或数据范围变化后，实现类会在事务提交后撤销受影响用户的 Redis 会话。</li>
 * </ul>
 */
public interface RoleService {

    /**
     * EP-073 角色列表。
     *
     * @return 全部未删除角色（按 id 升序）
     */
    List<RoleVO> listRoles();

    /**
     * EP-074 创建角色。
     *
     * <p>实现要点：role_code 全局唯一；必须携带 Idempotency-Key（缺失/空白/超长返回 400 + 10001）；
     * 同一用户同一内容的幂等重放只真正创建一次；成功后写审计日志。</p>
     *
     * @param request        创建角色请求（已通过 DTO 基础校验）
     * @param idempotencyKey 幂等键请求头
     * @return 新建角色信息
     */
    RoleVO createRole(RoleCreateRequest request, String idempotencyKey);

    /**
     * EP-075 修改角色。
     *
     * <p>实现要点：必须携带 role.version 和 Idempotency-Key；role_name 与 data_scope 至少提交一项；
     * 乐观锁更新成功后才写审计，若数据范围变化则撤销该角色全部用户的旧会话。</p>
     *
     * @param roleId         角色 ID
     * @param request        修改角色请求
     * @param idempotencyKey 幂等键请求头
     * @return 角色 ID 与更新后的 version
     */
    IdVersionVO updateRole(Long roleId, RoleUpdateRequest request, String idempotencyKey);

    /**
     * EP-077 查询角色权限。
     *
     * @param roleId 角色 ID
     * @return 角色当前已授权的 menuId 列表、角色 version 与全量权限资源树
     */
    RolePermissionVO getRolePermissions(Long roleId);

    /**
     * EP-078 替换角色权限。
     *
     * <p>实现要点：必须携带 role.version 和 Idempotency-Key；menu_ids 必须先确认菜单存在且启用；
     * 事务内更新角色版本并「先删后插」重建 sys_role_menu；提交后写审计并撤销该角色用户旧会话。</p>
     *
     * @param roleId         角色 ID
     * @param request        授权请求（menu_ids 可为空数组表示清空）
     * @param idempotencyKey 幂等键请求头
     * @return 角色 ID 与新的角色 version
     */
    RoleVersionVO replaceRolePermissions(
            Long roleId,
            RolePermissionUpdateRequest request,
            String idempotencyKey
    );
}
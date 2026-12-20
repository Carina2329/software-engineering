package com.campus.contest.module.system.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.system.dto.RoleCreateRequest;
import com.campus.contest.module.system.dto.RolePermissionUpdateRequest;
import com.campus.contest.module.system.dto.RoleUpdateRequest;
import com.campus.contest.module.system.service.RoleService;
import com.campus.contest.module.system.vo.IdVersionVO;
import com.campus.contest.module.system.vo.RolePermissionVO;
import com.campus.contest.module.system.vo.RoleVO;
import com.campus.contest.module.system.vo.RoleVersionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色管理控制器（EP-073 ~ EP-075、EP-077、EP-078）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属模块：RBAC 权限 → 系统管理（system）模块的接口层。</li>
 *   <li>类内结构：只注入 {@link RoleService} 一个依赖，五个方法一一对应五个契约接口：
 *       <ol>
 *         <li>{@link #listRoles()} —— EP-073 角色列表（GET /api/v1/roles）</li>
 *         <li>{@link #createRole} —— EP-074 创建角色（POST /api/v1/roles）</li>
 *         <li>{@link #updateRole} —— EP-075 修改角色（PATCH /api/v1/roles/{role_id}）</li>
 *         <li>{@link #getRolePermissions} —— EP-077 查询角色权限（GET /api/v1/roles/{role_id}/menus）</li>
 *         <li>{@link #replaceRolePermissions} —— EP-078 替换角色权限（PUT /api/v1/roles/{role_id}/menus）</li>
 *       </ol>
 *   </li>
 *   <li>调用链：本类只做「路由 + 功能权限注解 + 请求体校验」，
 *       业务规则（字段归一化、幂等、乐观锁、审计、会话撤销）全部在 RoleService 实现中完成。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>功能权限：每个接口的 {@code @PreAuthorize} 权限编码与 sys_menu.perms 种子数据保持一致，
 *       不在代码里另写一份权限清单，避免两处口径漂移。</li>
 *   <li>请求体校验：写接口使用 {@code @Valid} 触发 DTO 上的 Bean Validation，
 *       校验失败由公共异常处理器统一转为 400。</li>
 *   <li>幂等键：写接口的 Idempotency-Key 形参统一声明为 {@code required = false}，
 *       把请求透传进 Service 后由 Service 统一校验缺失/空白/超长并返回 400 + 10001，
 *       这样错误码风格与项目其他参数错误保持一致，而不是框架层直接 400。</li>
 *   <li>返回值：统一包裹为 {@link Result}，前端只需处理一种响应结构。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/roles")
@RequiredArgsConstructor
public class RoleController {

    /** 角色业务服务：本控制器的全部业务逻辑都委托给它。 */
    private final RoleService roleService;

    /**
     * EP-073 角色列表。
     *
     * <p>实现：校验请求方拥有 {@code system:role:list} 权限后，直接返回 RoleService 查出的全部角色。</p>
     */
    @GetMapping
    @PreAuthorize("hasAuthority('system:role:list')") // 功能权限：查询角色列表
    public Result<List<RoleVO>> listRoles() {
        // 调用服务层查询角色列表并包装成统一响应
        return Result.ok(roleService.listRoles());
    }

    /**
     * EP-074 创建角色。
     *
     * <p>实现：{@code @Valid} 先做 DTO 字段校验（role_code / role_name / data_scope），
     * 之后交给 Service 完成幂等判重、角色编码唯一性校验、写库与审计。</p>
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED) // 创建成功返回 HTTP 201，与 OpenAPI 契约一致
    @PreAuthorize("hasAuthority('system:role:create')") // 功能权限：创建角色
    public Result<RoleVO> createRole(
            @Valid @RequestBody RoleCreateRequest request, // 请求体：触发 Bean Validation，校验不通过直接 400
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
            // 幂等键：契约要求必填，但声明 required=false 透传到 Service 统一校验，
            // 缺失时由 Service 抛出 400 + 10001（而不是 Spring 框架直接拒绝）
    ) {
        // 委托 Service 创建角色；Service 内部做幂等重放与唯一编码校验
        return Result.ok(roleService.createRole(request, idempotencyKey));
    }

    /**
     * EP-075 修改角色。
     *
     * <p>实现：{@code @Valid} 校验 version 必填且非负、role_name 最长 32 位；
     * “role_name 与 data_scope 至少提交一项”由 Service 校验；成功后返回新版本号。</p>
     */
    @PatchMapping("/{role_id}")
    @PreAuthorize("hasAuthority('system:role:update')") // 功能权限：修改角色
    public Result<IdVersionVO> updateRole(
            @PathVariable("role_id") Long roleId, // 路径参数：待修改角色 ID
            @Valid @RequestBody RoleUpdateRequest request, // 请求体：version 与可选的 role_name/data_scope
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
            // 幂等键：同样透传到 Service 统一校验必填与长度
    ) {
        // 委托 Service 修改角色，返回 角色 ID + 更新后的乐观锁版本号
        return Result.ok(roleService.updateRole(roleId, request, idempotencyKey));
    }

    /**
     * EP-077 查询角色权限。
     *
     * <p>实现：返回该角色当前已授权的菜单/权限 ID 列表、角色 version 以及全量权限资源树，
     * 供前端授权界面回显与勾选。</p>
     */
    @GetMapping("/{role_id}/menus")
    @PreAuthorize("hasAuthority('system:role:list')") // 功能权限：与角色列表共用查询权限
    public Result<RolePermissionVO> getRolePermissions(@PathVariable("role_id") Long roleId) {
        // 委托 Service 查询角色已授权限与全量资源树
        return Result.ok(roleService.getRolePermissions(roleId));
    }

    /**
     * EP-078 替换角色权限。
     *
     * <p>实现：{@code @Valid} 校验 menu_ids 与 version 不能为 null（menu_ids 允许空数组表示清空权限）；
     * Service 在事务内做乐观锁更新、先删后插重建角色-菜单关系，并在提交后撤销该角色用户的旧会话。</p>
     */
    @PutMapping("/{role_id}/menus")
    @PreAuthorize("hasAuthority('system:role:authorize')") // 功能权限：角色授权（替换权限）
    public Result<RoleVersionVO> replaceRolePermissions(
            @PathVariable("role_id") Long roleId, // 路径参数：被授权角色 ID
            @Valid @RequestBody RolePermissionUpdateRequest request, // 请求体：菜单 ID 列表 + 角色 version
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
            // 幂等键：透传到 Service 统一校验必填与长度
    ) {
        // 委托 Service 整体替换角色权限，返回 角色 ID + 新的角色版本号
        return Result.ok(roleService.replaceRolePermissions(roleId, request, idempotencyKey));
    }
}
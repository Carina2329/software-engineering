package com.campus.contest.module.system.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.system.service.PermissionResourceService;
import com.campus.contest.module.system.vo.PermissionResourceVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 权限资源控制器（EP-076 权限资源树、EP-008 当前用户菜单）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属模块：RBAC 权限 → 权限资源（sys_menu）只读接口层。</li>
 *   <li>依赖：{@link PermissionResourceService} 负责组树；{@link CurrentUserProvider} 提供当前登录用户 ID。</li>
 *   <li>接口：
 *       <ol>
 *         <li>GET /api/v1/menus —— EP-076 全量权限资源树（管理员勾选授权用，需要 system:menu:list）</li>
 *         <li>GET /api/v1/menus/current —— EP-008 当前用户菜单树（所有已登录用户）</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>sys_menu 是目录、菜单、按钮/API 权限的统一资源树，perms 字段就是 @PreAuthorize 使用的权限编码，
 *       不在代码里另存一份权限清单。</li>
 *   <li>/menus/current 面向所有已登录用户，不加 @PreAuthorize，由 SecurityConfig 的
 *       anyRequest().authenticated() 兜底认证。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/menus")
@RequiredArgsConstructor
public class PermissionResourceController {

    /** 权限资源服务：负责 sys_menu 树构建与按用户合并授权。 */
    private final PermissionResourceService permissionResourceService;

    /** 当前登录用户提供者：用于从安全上下文取当前用户 ID。 */
    private final CurrentUserProvider currentUserProvider;

    /**
     * EP-076 权限资源树。
     *
     * <p>实现：校验 system:menu:list 权限后，返回 sys_menu 全量树（按 sort_no、id 升序）。</p>
     */
    @GetMapping
    @PreAuthorize("hasAuthority('system:menu:list')") // 功能权限：查看全量权限资源树
    public Result<List<PermissionResourceVO>> menuTree() {
        // 委托服务层构建并返回全量权限资源树
        return Result.ok(permissionResourceService.menuTree());
    }

    /**
     * EP-008 当前用户菜单。
     *
     * <p>实现：从安全上下文取出当前用户 ID，交给服务层合并角色权限并返回目录/菜单/按钮三级树。</p>
     */
    @GetMapping("/current")
    // 注意：此处刻意不加 @PreAuthorize，所有已登录用户都可读取自己的菜单，由认证过滤器兜底
    public Result<List<PermissionResourceVO>> currentUserMenuTree() {
        // 取当前登录用户 ID 并查询其可见菜单树
        return Result.ok(permissionResourceService.currentUserMenuTree(currentUserProvider.requireUserId()));
    }
}
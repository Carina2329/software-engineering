package com.campus.contest.module.system.service;

import com.campus.contest.module.system.vo.PermissionResourceVO;

import java.util.List;

/**
 * 权限资源树（sys_menu）只读查询服务接口。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务接口，实现类为 {@code PermissionResourceServiceImpl}。</li>
 *   <li>数据模型：sys_menu 是目录、菜单和按钮/API 权限的统一资源树，
 *       {@code perms} 即 @PreAuthorize 使用的权限编码。</li>
 *   <li>方法结构：{@link #menuTree()} 全量树（授权回显用）、
 *       {@link #currentUserMenuTree(Long)} 当前用户可见树（前端菜单用）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>树结构完全来自 sys_menu，不在代码里复制一份权限清单；</li>
 *   <li>当前用户菜单树通过「用户角色 → 角色菜单 → 补齐祖先节点 → 过滤停用节点 → 组树」四步得到。</li>
 * </ul>
 */
public interface PermissionResourceService {

    /**
     * EP-076 全量权限资源树，按 sort_no、id 升序返回，供管理员勾选授权。
     *
     * @return 权限资源树根节点列表
     */
    List<PermissionResourceVO> menuTree();

    /**
     * EP-008 当前用户菜单树：按用户角色合并 sys_role_menu，返回目录、菜单、按钮三级树。
     *
     * @param userId 当前登录用户 ID
     * @return 当前用户可见的权限资源树根节点列表
     */
    List<PermissionResourceVO> currentUserMenuTree(Long userId);
}
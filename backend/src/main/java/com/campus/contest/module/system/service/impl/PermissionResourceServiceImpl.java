package com.campus.contest.module.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.module.system.entity.SysMenuDO;
import com.campus.contest.module.system.entity.SysRoleMenuDO;
import com.campus.contest.module.system.entity.SysUserRoleDO;
import com.campus.contest.module.system.mapper.SysMenuMapper;
import com.campus.contest.module.system.mapper.SysRoleMenuMapper;
import com.campus.contest.module.system.mapper.SysUserRoleMapper;
import com.campus.contest.module.system.service.PermissionResourceService;
import com.campus.contest.module.system.vo.PermissionResourceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 权限资源树查询实现（对应接口 {@link PermissionResourceService}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → system 模块服务实现层。</li>
 *   <li>依赖：{@link SysMenuMapper}（sys_menu）、{@link SysUserRoleMapper}（用户-角色）、
 *       {@link SysRoleMenuMapper}（角色-菜单）。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>对外入口：{@link #menuTree()}（全量树）、{@link #currentUserMenuTree(Long)}（当前用户树）；</li>
 *         <li>私有辅助：{@link #loadAllMenus()} 查全量菜单并按 sort_no、id 排序；
 *             {@link #buildTree(List)} 按 parent_id 把菜单列表组装成三级树。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>树结构唯一来源</b>：完全来自 sys_menu，不在代码里复制一份权限清单；perms 即权限编码的唯一事实源。</li>
 *   <li><b>当前用户菜单树</b>分四步：
 *       <ol>
 *         <li>由 userId 查 sys_user_role 得到用户所有角色 ID；</li>
 *         <li>由角色 ID 查 sys_role_menu 得到已授权 menuId 集合；</li>
 *         <li>对每个已授权节点沿 parent_id 向上回溯，把祖先目录/菜单补齐到闭包集合（避免只有按钮授权时出现孤立的根节点）；</li>
 *         <li>从全量菜单里过滤出闭包内且 status = 1（启用）的节点，再调用 buildTree 组装。</li>
 *       </ol>
 *   </li>
 *   <li><b>组树规则</b>：先把节点按 sort_no、id 升序排序；每个节点按 parent_id 挂到父节点的 children 上，
 *       父节点不在集合内（或 parentId 为空、自引用）的节点提升为根节点，保证输出完整。</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class PermissionResourceServiceImpl implements PermissionResourceService {

    /** sys_menu.status：1 启用，0 停用 */
    private static final int RESOURCE_ENABLED = 1;

    /** 菜单/权限资源表 Mapper。 */
    private final SysMenuMapper menuMapper;
    /** 用户-角色关联表 Mapper：查当前用户拥有哪些角色。 */
    private final SysUserRoleMapper userRoleMapper;
    /** 角色-菜单关联表 Mapper：查角色的授权菜单。 */
    private final SysRoleMenuMapper roleMenuMapper;

    /**
     * EP-076 全量权限资源树。
     *
     * <p>实现：查询全量菜单（已按 sort_no、id 排序），交给 buildTree 组树后返回。</p>
     */
    @Override
    public List<PermissionResourceVO> menuTree() {
        // 加载全部菜单并按约定排序，然后组树返回
        return buildTree(loadAllMenus());
    }

    /**
     * EP-008 当前用户菜单树。
     *
     * <p>实现步骤：① userId 为空直接返回空树 → ② 查用户全部角色 ID（无角色返回空）
     * → ③ 查这些角色被授权的菜单 ID（无授权返回空）→ ④ 补齐祖先闭包并过滤停用节点 → ⑤ 组树。</p>
     */
    @Override
    public List<PermissionResourceVO> currentUserMenuTree(Long userId) {
        // ① 参数兜底：userId 为空时返回空列表
        if (userId == null) {
            return List.of();
        }
        // ② 查该用户的全部角色 ID（去重、保序）
        Set<Long> roleIds = userRoleMapper.selectList(
                        Wrappers.<SysUserRoleDO>lambdaQuery().eq(SysUserRoleDO::getUserId, userId)
                ).stream()
                .map(SysUserRoleDO::getRoleId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 没有角色 → 没有任何菜单可见
        if (roleIds.isEmpty()) {
            return List.of();
        }

        // ③ 查这些角色被授权的全部菜单 ID（多个角色取并集）
        Set<Long> grantedMenuIds = roleMenuMapper.selectList(
                        Wrappers.<SysRoleMenuDO>lambdaQuery().in(SysRoleMenuDO::getRoleId, roleIds)
                ).stream()
                .map(SysRoleMenuDO::getMenuId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 没有任何授权菜单 → 返回空树
        if (grantedMenuIds.isEmpty()) {
            return List.of();
        }

        // 加载全量菜单并建立 id -> 菜单 的索引
        List<SysMenuDO> allMenus = loadAllMenus();
        Map<Long, SysMenuDO> byId = new LinkedHashMap<>();
        allMenus.forEach(menu -> byId.put(menu.getId(), menu));

        // ④ 授权节点可能只包含按钮，必须把祖先目录和菜单一起补齐，避免出现孤立的根节点
        Set<Long> closure = new LinkedHashSet<>();
        for (Long grantedId : grantedMenuIds) {
            // 从已授权节点出发沿 parent_id 一路向上回溯
            SysMenuDO current = byId.get(grantedId);
            // closure.add 返回 false 说明该节点已访问过（或形成环），立即停止避免死循环
            while (current != null && closure.add(current.getId())) {
                Long parentId = current.getParentId();
                current = parentId == null ? null : byId.get(parentId);
            }
        }

        // 只保留闭包内且处于启用状态的菜单节点
        List<SysMenuDO> visibleMenus = allMenus.stream()
                .filter(menu -> closure.contains(menu.getId()))
                .filter(menu -> Objects.equals(RESOURCE_ENABLED, menu.getStatus()))
                .toList();
        // ⑤ 组树返回
        return buildTree(visibleMenus);
    }

    /**
     * 加载全部菜单（未删除，由 @TableLogic 自动过滤），按 sort_no 升序、id 升序排列。
     */
    private List<SysMenuDO> loadAllMenus() {
        // lambda 查询：两级排序保证同级节点顺序稳定
        return menuMapper.selectList(
                Wrappers.<SysMenuDO>lambdaQuery()
                        .orderByAsc(SysMenuDO::getSortNo)
                        .orderByAsc(SysMenuDO::getId)
        );
    }

    /**
     * 按 parent_id 组装三级树；父节点不在集合内的节点提升为根节点，保证输出完整。
     *
     * @param menus 待组树的菜单实体列表
     * @return 根节点 VO 列表
     */
    private List<PermissionResourceVO> buildTree(List<SysMenuDO> menus) {
        // 空集合直接返回空树
        if (menus == null || menus.isEmpty()) {
            return List.of();
        }
        // 拷贝一份再排序：sort_no 为空按 0 处理，再按 id 比较，保证顺序确定
        List<SysMenuDO> ordered = new ArrayList<>(menus);
        ordered.sort((left, right) -> {
            int bySort = Integer.compare(
                    left.getSortNo() == null ? 0 : left.getSortNo(),
                    right.getSortNo() == null ? 0 : right.getSortNo()
            );
            if (bySort != 0) {
                return bySort;
            }
            return Long.compare(
                    left.getId() == null ? 0L : left.getId(),
                    right.getId() == null ? 0L : right.getId()
            );
        });

        // 先为每个菜单创建对应 VO 节点，建立 id -> 节点 的索引
        Map<Long, PermissionResourceVO> nodes = new LinkedHashMap<>();
        ordered.forEach(menu -> nodes.put(menu.getId(), PermissionResourceVO.from(menu)));

        // 再按 parent_id 挂接：找不到父节点的节点作为根节点
        List<PermissionResourceVO> roots = new ArrayList<>();
        for (SysMenuDO menu : ordered) {
            PermissionResourceVO node = nodes.get(menu.getId());
            Long parentId = menu.getParentId();
            // parentId 为空或父节点不在当前节点集合内 → 提升为根节点
            PermissionResourceVO parent = parentId == null ? null : nodes.get(parentId);
            if (parent == null || parent == node) {
                roots.add(node);
            } else {
                // 挂到父节点的 children 列表末尾（已按排序顺序处理）
                parent.getChildren().add(node);
            }
        }
        return roots;
    }
}
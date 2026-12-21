package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * sys_role_menu 表实体：角色 → 权限资源（sys_menu）的多对多关联，是 RBAC 授权的落库结果。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>读取：PermissionResourceServiceImpl 生成当前用户菜单/权限树（EP-008）、RoleServiceImpl 查询角色已有权限（EP-077）。</li>
 *   <li>写入：RoleServiceImpl#doReplaceRolePermissions（EP-078）在同一 MySQL 事务内“先按 roleId 删除旧关联，
 *       再批量插入新关联”，保存的是“全选 + 半选”的资源 ID 集合。</li>
 *   <li>该表没有软删除与乐观锁字段：替换是物理删除 + 插入，并发控制由父表 sys_role.version 承担。</li>
 * </ul>
 */
@Data
@TableName("sys_role_menu")
public class SysRoleMenuDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long roleId;
    private Long menuId;
}

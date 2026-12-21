package com.campus.contest.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.system.entity.SysRoleMenuDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_role_menu 表 Mapper（角色-权限资源关联）。
 * 使用 MyBatis-Plus BaseMapper：RoleServiceImpl#doReplaceRolePermissions（EP-078）在事务内先 delete 旧关联再逐条 insert，
 * RoleServiceImpl#grantedMenuIds 与 PermissionResourceServiceImpl#currentUserMenuTree 按 roleId 查询已授权 menuId 集合。
 */
@Mapper
public interface SysRoleMenuMapper extends BaseMapper<SysRoleMenuDO> {
}

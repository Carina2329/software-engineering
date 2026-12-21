package com.campus.contest.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.system.entity.SysMenuDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_menu 表 Mapper（RBAC 权限资源树）。
 * 使用 MyBatis-Plus BaseMapper 的 selectList/selectById 等标准 CRUD，
 * 被 PermissionResourceServiceImpl（EP-076 全量资源树、EP-008 当前用户菜单树）与 RoleServiceImpl（EP-077/EP-078 校验资源有效性）使用。
 * @TableLogic 自动过滤 deleted = 1，因此查询结果均为有效资源。
 */
@Mapper
public interface SysMenuMapper extends BaseMapper<SysMenuDO> {
}

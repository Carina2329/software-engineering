package com.campus.contest.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.system.entity.SysRoleDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_role 表 Mapper（角色）。
 * 使用 MyBatis-Plus BaseMapper 标准 CRUD：RoleServiceImpl 用于 EP-073 列表、EP-074 创建、EP-075 修改、
 * EP-077/EP-078 查询与按 version 条件更新角色版本；UserAccessServiceImpl 用于解析 role_code → role_id。
 * 带 @Version 的实体 updateById 会由乐观锁插件自动追加 WHERE version = ?。
 */
@Mapper
public interface SysRoleMapper extends BaseMapper<SysRoleDO> {
}

package com.campus.contest.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.system.entity.SysOperLogDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_oper_log 的基础数据访问接口。
 *
 * <p>操作日志查询使用 MyBatis-Plus 的 Lambda 条件和分页插件，所有字段均为参数绑定；
 * 不提供按用户自由拼接 SQL 的能力，避免日志查询入口成为 SQL 注入点。</p>
 */
@Mapper
public interface SysOperLogMapper extends BaseMapper<SysOperLogDO> {
}

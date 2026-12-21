package com.campus.contest.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.system.entity.SysOperLogDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_oper_log 的基础数据访问接口（操作日志审计表，持久化事务审计落库的最后一步）。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>写入：AuditLogServiceImpl#record 通过 BaseMapper#insert 插入审计行；在业务事务内调用时与业务写操作同事务提交/回滚。</li>
 *   <li>读取：OperationLogQueryServiceImpl 用 LambdaQueryWrapper 按用户、模块、操作、结果、trace_id、时间范围分页查询
 *       （EP-010 列表 / EP-122 详情），所有字段均为参数绑定；不提供按用户自由拼接 SQL 的能力，避免日志查询入口成为 SQL 注入点。</li>
 *   <li>@TableLogic 自动过滤 deleted = 1 的历史记录。</li>
 * </ul>
 */
@Mapper
public interface SysOperLogMapper extends BaseMapper<SysOperLogDO> {
}

package com.campus.contest.module.system.service.impl;

import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.entity.SysOperLogDO;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 审计日志持久化实现（对应接口 {@link AuditLogService}），写入目标表 sys_oper_log。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限与持久化事务的公共审计落库实现。</li>
 *   <li>依赖：{@link SysOperLogMapper}（sys_oper_log 插入）、{@link LogSanitizer}（JSON 级递归脱敏）、
 *       {@link Clock}（可测试的业务时钟）。</li>
 *   <li>调用方：RoleServiceImpl / UserAccessServiceImpl / RbacSideEffectServiceImpl（角色、用户授权的成功审计）、
 *       ProfileServiceImpl（档案修改成功/失败审计）、ReviewRankingServiceImpl（EP-121 导出成功审计）、
 *       OperationLogAspect（AOP 兜底审计）等。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>不自行开启事务：事务边界由调用方决定——关键业务把“业务表修改 + 本方法 insert”放在同一事务里（失败一起回滚）；
 *       认证失败/AOP 旁路审计由调用方捕获异常做 best-effort。</li>
 *   <li>params 再次经 LogSanitizer#sanitizeJson 脱敏，保证密码、令牌、邮箱等敏感内容不落库。</li>
 *   <li>traceId 优先取命令携带值，缺失时从 MDC（TraceContext.currentTraceId()）补齐，与访问日志/响应头 trace_id 一致。</li>
 *   <li>createdAt 按 Asia/Shanghai 用注入的 Clock 生成；createdBy 在 userId 为空（匿名）时写 0，满足非空约束且不伪造账号。</li>
 *   <li>固定写入 deleted=0、version=0，插入后由数据库自增生成主键。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    /** 数据库表中的业务时间统一按 Asia/Shanghai 保存。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final SysOperLogMapper operLogMapper;
    /** 写入前再次脱敏，避免调用方直接传原始 JSON 造成敏感数据落库。 */
    private final LogSanitizer logSanitizer;
    private final Clock clock;

    /**
     * 把审计命令转换成 sys_oper_log 并插入。
     *
     * <p>params 先经 LogSanitizer 做 JSON 级递归脱敏；traceId 优先使用命令携带值，
     * 缺失时从当前 MDC 补齐，以便页面日志与服务器访问日志关联。createdBy 在匿名登录等
     * 无用户场景写 0，满足审计表非空约束且不伪造账号。</p>
     */
    @Override
    public void record(AuditLogCommand command) {
        // 命令字段 → sys_oper_log 实体字段（params 先脱敏，traceId/createdAt/createdBy 缺省补齐）
        SysOperLogDO log = new SysOperLogDO();
        log.setUserId(command.userId());
        log.setModule(command.module());
        log.setOperation(command.operation());
        log.setRequestUri(command.requestUri());
        log.setRequestMethod(command.requestMethod());
        log.setParams(logSanitizer.sanitizeJson(command.params()));
        log.setIp(command.ip());
        log.setDurationMs(command.durationMs());
        log.setResult(command.result());
        log.setTraceId(
                command.traceId() == null || command.traceId().isBlank()
                        ? TraceContext.currentTraceId()
                        : command.traceId()
        );
        // 使用注入的 Clock 而不是 LocalDateTime.now()，保证时间测试可控且时区统一。
        log.setCreatedAt(LocalDateTime.ofInstant(clock.instant(), BUSINESS_ZONE));
        log.setCreatedBy(command.userId() == null ? 0L : command.userId());
        log.setDeleted(0);
        log.setVersion(0);
        operLogMapper.insert(log);
    }
}

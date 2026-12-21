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
 * 审计日志持久化实现。
 *
 * <p>该实现不自行开启事务，事务边界由调用方决定：关键业务在一个事务里同时更新业务表并写入
 * sys_oper_log；认证审计和 AOP 旁路审计则由上层决定是否容忍失败。这样同一个写入能力既能满足
 * 强一致审计，也能用于高权威认证流程中的 best-effort 记录。</p>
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

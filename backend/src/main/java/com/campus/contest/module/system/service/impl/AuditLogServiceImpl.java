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

@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final SysOperLogMapper operLogMapper;
    private final LogSanitizer logSanitizer;
    private final Clock clock;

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
        log.setCreatedAt(LocalDateTime.ofInstant(clock.instant(), BUSINESS_ZONE));
        log.setCreatedBy(command.userId() == null ? 0L : command.userId());
        log.setDeleted(0);
        log.setVersion(0);
        operLogMapper.insert(log);
    }
}

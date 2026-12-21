package com.campus.contest.module.contest.service;

import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 竞赛与届次写操作的业务审计适配器。
 *
 * <p>与 AOP 文件日志不同，本服务由业务 Service 在事务内调用，审计写入失败会抛异常并随业务
 * 一起回滚。模块固定为 CONTEST，方法从当前请求读取 URI、HTTP 方法和 remoteAddr，
 * traceId 由 AuditLogServiceImpl 从当前 MDC 补齐。</p>
 */
@Service
@RequiredArgsConstructor
public class ContestAuditService {

    private static final String MODULE = "CONTEST";

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 记录一次成功或失败的竞赛业务动作。
     *
     * <p>业务调用方负责传入最小化的 params（通常为 ID、名称、状态等）；本方法负责序列化。
     * 序列化失败直接抛 IllegalStateException，使外层事务回滚，避免“业务成功但审计缺失”。</p>
     */
    public void record(Long operatorId, String operation, Object params) {
        HttpServletRequest request = currentRequest();
        try {
            auditLogService.record(new AuditLogCommand(
                    operatorId,
                    MODULE,
                    operation,
                    request == null ? null : request.getRequestURI(),
                    request == null ? null : request.getMethod(),
                    objectMapper.writeValueAsString(params),
                    request == null ? null : request.getRemoteAddr(),
                    0,
                    0,
                    null
            ));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("竞赛业务审计参数无法序列化", exception);
        }
    }

    /** 读取当前 Servlet 请求；非 Web 调用时返回 null，由审计字段允许空值兼容。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}

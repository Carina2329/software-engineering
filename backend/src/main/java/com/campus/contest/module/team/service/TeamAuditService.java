package com.campus.contest.module.team.service;

import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 队伍、报名和审批写操作的业务审计适配器。
 *
 * <p>该服务用于与业务数据同事务的强一致审计：序列化或数据库写入失败会向调用方抛出异常，
 * 由业务事务统一回滚。调用方只传必要的队伍、报名轮次、状态和原因摘要，不传密码、令牌和完整
 * 成员隐私信息。</p>
 */
@Service
@RequiredArgsConstructor
public class TeamAuditService {

    private static final String MODULE = "TEAM";

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 写入 TEAM 模块审计。
     *
     * <p>requestUri、HTTP 方法和客户端 remoteAddr 在 Web 请求中自动补全；后台任务没有请求时
     * 允许为空。traceId 留空让 AuditLogServiceImpl 从 MDC 读取，保证同事务日志可关联。</p>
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
            throw new IllegalStateException("队伍业务审计参数无法序列化", exception);
        }
    }

    /** 当前线程无 HTTP 请求时返回 null，不伪造来源 IP 或 URI。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}

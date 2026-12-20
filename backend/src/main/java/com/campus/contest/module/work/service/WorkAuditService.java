package com.campus.contest.module.work.service;

import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 作品草稿、材料、提交和撤回的强一致审计适配器。
 *
 * <p>本类不自行开启事务，由 WorkSubmissionServiceImpl 的业务事务包围；因此审计插入失败会
 * 回滚业务修改，满足“审计失败不得报告完全成功”的公共约束。params 只记录作品、材料和状态
 * 标识，不记录文件内容或下载地址中的敏感查询参数。</p>
 */
@Service
@RequiredArgsConstructor
public class WorkAuditService {

    private static final String MODULE = "WORK";

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 写入 WORK 模块审计。
     *
     * <p>requestUri、HTTP 方法和 remoteAddr 只在 Web 请求内采集；后台任务允许为空。
     * JSON 序列化失败抛 IllegalStateException，故意不让业务事务继续提交。</p>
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
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("作品业务审计参数无法序列化", exception);
        }
    }

    /** 获取当前请求，非 Web 线程返回 null。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}

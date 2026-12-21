package com.campus.contest.module.system.service;

import com.campus.contest.common.log.EmailMasker;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.dto.LoginRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证流程的审计适配器。
 *
 * <p>登录和退出属于高频安全事件，本类只整理最小必要字段后交给 {@link AuditLogService}：
 * 登录方式、用户名或脱敏邮箱、客户端 IP、结果码、耗时和请求 URI。密码、验证码、OTP、
 * JWT、Refresh Token 和 Cookie 永远不会出现在这里。</p>
 *
 * <p>认证审计采用 best-effort：审计写入失败只写 WARN，不回滚已经完成的登录会话；
 * 对登录失败事件也不能因为审计异常改变原始认证结果。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthAuditService {

    private static final int MAX_DURATION_MS = Integer.MAX_VALUE;

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 记录一次登录尝试。
     *
     * <p>用户名只在登录请求中本来就存在时记录；邮箱统一经过 EmailMasker。缺少 loginType
     * 的异常请求仍保留可用的用户标识和结果，避免失败事件完全缺失。</p>
     */
    public void recordLogin(
            LoginRequest request,
            Long userId,
            String clientIp,
            int result,
            long durationNanos,
            String requestUri
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        // 使用 LinkedHashMap 固定 JSON 字段顺序，便于人工对比日志和测试断言。
        if (request != null && request.getLoginType() != null) {
            params.put("login_type", request.getLoginType().name());
        }
        if (request != null && request.getUsername() != null) {
            params.put("username", request.getUsername());
        }
        if (request != null && request.getEmail() != null) {
            params.put("email", EmailMasker.mask(request.getEmail()));
        }
        record(userId, "LOGIN", clientIp, result, durationNanos, requestUri, params);
    }

    /**
     * 记录退出登录。
     *
     * <p>退出时用户 ID 可能已在会话吊销后才确定，因此这里保持 null，依靠 requestUri、
     * 结果、客户端 IP 和 traceId 追踪事件。</p>
     */
    public void recordLogout(
            String clientIp,
            int result,
            long durationNanos,
            String requestUri
    ) {
        record(null, "LOGOUT", clientIp, result, durationNanos, requestUri, Map.of());
    }

    /**
     * 统一构造 AuditLogCommand 并写入。
     *
     * <p>durationNanos 转换成毫秒并做非负、int 上限保护；序列化或数据库异常都在本方法内
     * 转换为 WARN，确保认证主流程不受审计系统可用性影响。</p>
     */
    private void record(
            Long userId,
            String operation,
            String clientIp,
            int result,
            long durationNanos,
            String requestUri,
            Map<String, Object> params
    ) {
        try {
            long durationMs = Math.max(0, durationNanos / 1_000_000);
            auditLogService.record(new AuditLogCommand(
                    userId,
                    "AUTH",
                    operation,
                    requestUri,
                    "POST",
                    objectMapper.writeValueAsString(params),
                    clientIp,
                    (int) Math.min(durationMs, MAX_DURATION_MS),
                    result,
                    null
            ));
        } catch (RuntimeException e) {
            // 数据库不可用、连接池满等运行时异常只降级，不改变登录结果。
            log.warn("认证审计写入失败: {}", e.getClass().getSimpleName());
        } catch (Exception e) {
            // Jackson 序列化异常同样只记录异常类型，避免在异常消息中带出敏感字段。
            log.warn("认证审计参数序列化失败: {}", e.getClass().getSimpleName());
        }
    }
}

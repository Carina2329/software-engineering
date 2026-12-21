package com.campus.contest.module.system.service;

import com.campus.contest.common.log.EmailMasker;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 注册、找回密码申请和重置确认的审计适配器。
 *
 * <p>该服务把账号流程整理成稳定的审计事件，写入前只保留 username 或脱敏后的 email；
 * 密码、验证码、OTP challenge、重置新密码等敏感值不会进入 AuditLogCommand。
 * 账号流程的审计失败同样采用 best-effort，不能把已经完成的密码重置误报为失败。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountAuditService {

    private static final int MAX_DURATION_MS = Integer.MAX_VALUE;

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /** 记录注册结果；成功时保留新用户 ID，失败时按实际上下文决定是否为空。 */
    public void recordRegister(
            Long userId,
            String username,
            String email,
            String clientIp,
            int result,
            long durationNanos,
            String requestUri
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (username != null) {
            params.put("username", username);
        }
        if (email != null) {
            params.put("email", EmailMasker.mask(email));
        }
        record(userId, "REGISTER", clientIp, result, durationNanos, requestUri, params);
    }

    /** 记录找回密码邮件申请；邮箱只保存脱敏后的部分，不记录验证码和 challenge。 */
    public void recordPasswordResetRequest(
            String email,
            String clientIp,
            int result,
            long durationNanos,
            String requestUri
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (email != null) {
            params.put("email", EmailMasker.mask(email));
        }
        record(null, "PASSWORD_RESET_REQUEST", clientIp, result, durationNanos, requestUri, params);
    }

    /** 记录密码重置确认；保留已确认用户 ID，便于安全审计关联。 */
    public void recordPasswordResetConfirm(
            Long userId,
            String email,
            String clientIp,
            int result,
            long durationNanos,
            String requestUri
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (email != null) {
            params.put("email", EmailMasker.mask(email));
        }
        record(userId, "PASSWORD_RESET_CONFIRM", clientIp, result, durationNanos, requestUri, params);
    }

    /**
     * 统一落库入口。
     *
     * <p>耗时转为毫秒并防止 int 溢出；写入异常和 JSON 序列化异常都被吸收为 WARN，
     * 避免审计旁路故障改变注册或找回密码的最终响应。</p>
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
            log.warn("账号流程审计写入失败: {}", e.getClass().getSimpleName());
        } catch (Exception e) {
            log.warn("账号流程审计参数序列化失败: {}", e.getClass().getSimpleName());
        }
    }
}

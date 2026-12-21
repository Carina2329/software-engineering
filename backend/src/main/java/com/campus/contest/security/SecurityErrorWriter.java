package com.campus.contest.security;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.common.trace.ClientIpResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 在 Spring Security 过滤器阶段输出统一 Result 响应。
 */
@Slf4j
@Component
public class SecurityErrorWriter {

    private final ObjectMapper objectMapper;
    private final ClientIpResolver clientIpResolver;

    public SecurityErrorWriter(
            ObjectMapper objectMapper,
            @Value("${app.trace.trust-proxy-headers:false}") boolean trustProxyHeaders
    ) {
        this.objectMapper = objectMapper;
        this.clientIpResolver = new ClientIpResolver(trustProxyHeaders);
    }

    public void writeSecurityError(
            HttpServletRequest request,
            HttpServletResponse response,
            ErrorCode errorCode,
            SecurityErrorReason reason,
            Authentication authentication
    ) throws IOException {
        writeSecurityError(
                request,
                response,
                errorCode.getCode(),
                errorCode.getMessage(),
                reason,
                authentication
        );
    }

    public void writeSecurityError(
            HttpServletRequest request,
            HttpServletResponse response,
            int code,
            String message,
            SecurityErrorReason reason,
            Authentication authentication
    ) throws IOException {
        var httpStatus = ErrorCode.resolveHttpStatus(code);
        logSecurityError(request, code, httpStatus.value(), reason, authentication, httpStatus.is5xxServerError());

        response.setStatus(httpStatus.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), Result.fail(code, message));
    }

    private void logSecurityError(
            HttpServletRequest request,
            int code,
            int httpStatusCode,
            SecurityErrorReason reason,
            Authentication authentication,
            boolean serverFailure
    ) {
        String method = request == null ? "-" : request.getMethod();
        String uri = request == null ? "-" : request.getRequestURI();
        String clientIp = request == null ? "-" : clientIpResolver.resolve(request);
        if (clientIp == null) {
            clientIp = "-";
        }
        Long userId = null;
        Set<String> roles = Set.of();
        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            userId = user.userId();
            roles = user.roleCodes();
        }
        String roleText = roles.isEmpty() ? "-" : roles.toString();
        String userText = userId == null ? "-" : String.valueOf(userId);

        if (serverFailure) {
            log.error(
                    "安全处理依赖异常: reason={} code={} httpStatus={} method={} uri={} ip={} userId={} roles={}",
                    reason, code, httpStatusCode, method, uri, clientIp, userText, roleText
            );
        } else {
            log.warn(
                    "安全访问被拒绝: reason={} code={} httpStatus={} method={} uri={} ip={} userId={} roles={}",
                    reason, code, httpStatusCode, method, uri, clientIp, userText, roleText
            );
        }
    }
}

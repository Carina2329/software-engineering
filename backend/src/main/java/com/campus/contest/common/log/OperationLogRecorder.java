package com.campus.contest.common.log;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.trace.ClientIpResolver;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.concurrent.TimeUnit;

/**
 * AOP 操作日志统一记录器。
 *
 * <p>日志采集失败只写 WARN，不影响业务返回和原始异常；关键业务的事务内审计
 * 仍由现有 AuditLogService 在业务事务中完成。</p>
 */
@Slf4j
@Component
public class OperationLogRecorder {

    private static final Logger OPERATION_LOGGER = LoggerFactory.getLogger("OPERATION_LOG");

    private final LogSanitizer sanitizer;
    private final AuditLogService auditLogService;
    private final ClientIpResolver clientIpResolver;

    public OperationLogRecorder(
            LogSanitizer sanitizer,
            AuditLogService auditLogService,
            @Value("${app.trace.trust-proxy-headers:false}") boolean trustProxyHeaders
    ) {
        this.sanitizer = sanitizer;
        this.auditLogService = auditLogService;
        this.clientIpResolver = new ClientIpResolver(trustProxyHeaders);
    }

    public void record(Invocation invocation) {
        int durationMs = durationMillis(invocation.durationNanos());
        int resultCode = resultCode(invocation.failure());
        String resultLabel = resultCode == 0 ? "SUCCESS" : "FAIL";
        HttpServletRequest request = currentRequest();
        String requestMethod = request == null ? null : request.getMethod();
        String requestUri = request == null ? null : request.getRequestURI();
        String clientIp = request == null ? null : clientIpResolver.resolve(request);
        Long userId = currentUserId();
        String params = safeParams(invocation);
        String method = requestMethod == null ? "-" : requestMethod;
        String uri = requestUri == null ? "-" : requestUri;
        String ip = clientIp == null ? "-" : clientIp;
        String user = userId == null ? "-" : String.valueOf(userId);
        String handler = invocation.methodName() == null ? "-" : invocation.methodName();

        try {
            if (resultCode == 0) {
                OPERATION_LOGGER.info(
                        "event=OPERATION module={} operation={} handler={} userId={} method={} uri={} ip={} result={} errorCode={} durationMs={} params={}",
                        invocation.module(),
                        invocation.operation(),
                        handler,
                        user,
                        method,
                        uri,
                        ip,
                        resultLabel,
                        resultCode,
                        durationMs,
                        params == null ? "-" : params
                );
            } else {
                OPERATION_LOGGER.warn(
                        "event=OPERATION module={} operation={} handler={} userId={} method={} uri={} ip={} result={} errorCode={} durationMs={} params={}",
                        invocation.module(),
                        invocation.operation(),
                        handler,
                        user,
                        method,
                        uri,
                        ip,
                        resultLabel,
                        resultCode,
                        durationMs,
                        params == null ? "-" : params
                );
            }
        } catch (Throwable fileFailure) {
            log.warn(
                    "AOP 操作日志写文件失败: module={} operation={} error={}",
                    invocation.module(),
                    invocation.operation(),
                    fileFailure.getClass().getSimpleName()
            );
        }

        if (invocation.persistDb()) {
            persistToDatabase(
                    invocation,
                    userId,
                    requestUri,
                    requestMethod,
                    clientIp,
                    durationMs,
                    resultCode,
                    params
            );
        }
    }

    private String safeParams(Invocation invocation) {
        try {
            return sanitizer.sanitizePayload(
                    invocation.parameterNames(),
                    invocation.arguments(),
                    invocation.logParams(),
                    invocation.result()
            );
        } catch (Throwable sanitizerFailure) {
            log.warn(
                    "AOP 操作日志参数脱敏失败: module={} operation={} error={}",
                    invocation.module(),
                    invocation.operation(),
                    sanitizerFailure.getClass().getSimpleName()
            );
            return LogSanitizer.UNSERIALIZABLE;
        }
    }

    private void persistToDatabase(
            Invocation invocation,
            Long userId,
            String requestUri,
            String requestMethod,
            String clientIp,
            int durationMs,
            int resultCode,
            String params
    ) {
        try {
            auditLogService.record(new AuditLogCommand(
                    userId,
                    invocation.module(),
                    invocation.operation(),
                    requestUri,
                    requestMethod,
                    params,
                    clientIp,
                    durationMs,
                    resultCode,
                    TraceContext.currentTraceId()
            ));
        } catch (Throwable databaseFailure) {
            log.warn(
                    "AOP 操作日志落库失败: module={} operation={} error={}",
                    invocation.module(),
                    invocation.operation(),
                    databaseFailure.getClass().getSimpleName()
            );
        }
    }

    private int resultCode(Throwable failure) {
        if (failure == null) {
            return 0;
        }
        if (failure instanceof BizException bizException && bizException.getCode() != null) {
            return bizException.getCode();
        }
        if (failure instanceof AccessDeniedException) {
            return ErrorCode.FUNCTION_FORBIDDEN.getCode();
        }
        if (failure instanceof AuthenticationException) {
            return ErrorCode.UNAUTHENTICATED.getCode();
        }
        return ErrorCode.INTERNAL_ERROR.getCode();
    }

    private int durationMillis(long durationNanos) {
        long milliseconds = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(durationNanos));
        return (int) Math.min(milliseconds, Integer.MAX_VALUE);
    }

    private Long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return null;
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    public record Invocation(
            String module,
            String operation,
            boolean persistDb,
            boolean logParams,
            String methodName,
            String[] parameterNames,
            Object[] arguments,
            Object result,
            Throwable failure,
            long durationNanos
    ) {
    }
}

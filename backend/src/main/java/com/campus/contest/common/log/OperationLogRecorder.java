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
 * <p>该类把一次方法调用统一输出到两个相互独立的通道：</p>
 * <ul>
 *   <li>名为 {@code OPERATION_LOG} 的专用文件日志，便于按模块、操作人和 traceId 排查；</li>
 *   <li>可选的 {@code sys_oper_log} 数据库记录，供 EP-010 / EP-122 在页面查询。</li>
 * </ul>
 *
 * <p>日志采集属于旁路能力，任何通道失败都只写 WARN，不能改变业务返回或原始异常。
 * 需要与业务数据同事务提交的关键审计仍必须由业务 Service 在同一事务中调用
 * {@link AuditLogService}，不能依赖本记录器。</p>
 */
@Slf4j
@Component
public class OperationLogRecorder {

    /**
     * 专用操作日志器。Logback 中为该名称单独配置 operation.log 与独立滚动策略，
     * 并关闭向 root 的 additivity，避免同一操作重复写入 application.log。
     */
    private static final Logger OPERATION_LOGGER = LoggerFactory.getLogger("OPERATION_LOG");

    /** 负责参数和响应 ID 的白名单提取、敏感字段递归脱敏和长度截断。 */
    private final LogSanitizer sanitizer;
    /** 数据库审计入口；是否调用由 @OperationLog.persistDb 决定。 */
    private final AuditLogService auditLogService;
    /** 统一解析客户端 IP，只有可信代理场景才采信 X-Real-IP。 */
    private final ClientIpResolver clientIpResolver;

    /**
     * @param sanitizer 参数/响应脱敏器
     * @param auditLogService persistDb=true 时使用的数据库审计入口
     * @param trustProxyHeaders 是否只接受可信代理写入的 X-Real-IP
     */
    public OperationLogRecorder(
            LogSanitizer sanitizer,
            AuditLogService auditLogService,
            @Value("${app.trace.trust-proxy-headers:false}") boolean trustProxyHeaders
    ) {
        // 把 trust-proxy-headers 固化在构造阶段，后续请求处理不需要反复读取配置。
        this.sanitizer = sanitizer;
        this.auditLogService = auditLogService;
        this.clientIpResolver = new ClientIpResolver(trustProxyHeaders);
    }

    /**
     * 记录一次 Controller 调用。
     *
     * <p>记录顺序固定：先输出专用文件日志，再根据 persistDb 决定是否落库。文件日志失败
     * 不会阻止数据库记录，数据库记录失败也不会反向影响业务结果。参数在进入两个通道前
     * 统一脱敏，确保密码、令牌、OTP、Cookie 和文件内容不会进入日志。</p>
     */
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

        // 第一通道：结构化文本日志。成功使用 INFO，失败使用 WARN，失败日志不记录原始参数。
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

        // 第二通道：仅对显式声明 persistDb=true 的接口写数据库，避免与事务内审计重复。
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

    /**
     * 对参数与返回结果做统一脱敏。
     *
     * <p>脱敏器本身若出现序列化异常，不能把原始参数退回日志，因此统一降级为
     * {@link LogSanitizer#UNSERIALIZABLE}，宁可损失排查信息也不泄露敏感内容。</p>
     */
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

    /**
     * 将已脱敏的结果写入数据库审计表。
     *
     * <p>这里不在事务模板内，也不传播数据库异常：它服务于非关键、可失败的展示型审计。
     * 业务强一致审计必须在调用方事务中完成。</p>
     */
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

    /**
     * 把业务异常映射为统一数字结果码。
     *
     * <p>BizException 保留原业务码；未认证和越权分别映射现有公共码；未知异常统一归类为
     * INTERNAL_ERROR，避免把底层异常类名或堆栈写入 sys_oper_log。</p>
     */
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

    /** 将纳秒耗时转成非负毫秒，并避免极端长耗时溢出数据库 INT 字段。 */
    private int durationMillis(long durationNanos) {
        long milliseconds = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(durationNanos));
        return (int) Math.min(milliseconds, Integer.MAX_VALUE);
    }

    /** 从 Spring Security 上下文读取当前审计用户；匿名请求安全返回 null。 */
    private Long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return null;
    }

    /** 读取当前 Servlet 请求；后台任务或非 Web 线程中安全返回 null。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    /**
     * 一次已结束方法调用的不可变快照。
     *
     * <p>记录器不在切面中直接拼日志，而是先把采集事实封装为 record，避免 HTTP 上下文、
     * 安全上下文或参数数组在真正记录时再次变化。arguments/result/failure 只在内存中短暂
     * 传递，不会原样写日志或落库。</p>
     */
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

package com.campus.contest.common.trace;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 请求 trace ID 的 Servlet 过滤器。
 *
 * <p>该过滤器以最高优先级运行，必须在认证、安全、MVC 和日志切面之前建立 trace 上下文：</p>
 * <ol>
 *   <li>默认不信任客户端传入的追踪头，而是为每个请求生成新的随机 ID；</li>
 *   <li>仅当部署在可信 Nginx 后且显式开启 trust-proxy-headers 时，才复用合法的
 *       X-Request-ID / X-Trace-Id；</li>
 *   <li>把最终 ID 同时写回 X-Trace-Id 和 X-Request-ID 响应头，保证前端和网关日志可关联；</li>
 *   <li>请求链执行结束后在 finally 中清理 MDC，避免线程复用造成 trace 串线。</li>
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    private final boolean trustProxyHeaders;

    /** 供不需要 Spring 注入的单元测试使用，默认采用最安全的“不信任客户端头”策略。 */
    public TraceIdFilter() {
        this(false);
    }

    /**
     * 生产构造器。
     *
     * <p>{@code app.trace.trust-proxy-headers} 只允许在受控反向代理后开启；
     * 直连后端时保持 false，避免客户端伪造追踪号污染日志。</p>
     */
    @Autowired
    public TraceIdFilter(
            @Value("${app.trace.trust-proxy-headers:false}") boolean trustProxyHeaders
    ) {
        this.trustProxyHeaders = trustProxyHeaders;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        // 只有可信代理场景才尝试复用上游 X-Request-ID/X-Trace-Id，否则强制生成新值。
        String incomingTraceId = trustProxyHeaders ? resolveIncomingTraceId(request) : null;
        String traceId = TraceContext.startTrace(incomingTraceId);
        // 响应头在业务处理前写入，即使业务最终走全局异常处理也能返回同一个 trace ID。
        response.setHeader(TraceContext.HEADER_NAME, traceId);
        response.setHeader(TraceContext.REQUEST_ID_HEADER_NAME, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 线程池会复用线程，必须清除 MDC，否则下一个请求可能沿用错误 trace ID。
            TraceContext.clear();
        }
    }

    /**
     * 优先读取 X-Request-ID，再读取 X-Trace-Id；两者都必须通过格式校验。
     *
     * <p>Nginx 写入 X-Request-ID 的场景优先使用该值。非法候选值不报错，而是由
     * {@link TraceContext#startTrace(String)} 自动降级为服务端新 ID。</p>
     */
    private String resolveIncomingTraceId(HttpServletRequest request) {
        String requestId = request.getHeader(TraceContext.REQUEST_ID_HEADER_NAME);
        if (TraceContext.isAcceptableTraceId(requestId)) {
            return requestId;
        }
        String traceId = request.getHeader(TraceContext.HEADER_NAME);
        return TraceContext.isAcceptableTraceId(traceId) ? traceId : null;
    }
}

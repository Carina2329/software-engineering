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
 * 为每个请求生成服务端 trace ID，并在响应头和响应体中返回。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    private final boolean trustProxyHeaders;

    public TraceIdFilter() {
        this(false);
    }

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
        String incomingTraceId = trustProxyHeaders ? resolveIncomingTraceId(request) : null;
        String traceId = TraceContext.startTrace(incomingTraceId);
        response.setHeader(TraceContext.HEADER_NAME, traceId);
        response.setHeader(TraceContext.REQUEST_ID_HEADER_NAME, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceContext.clear();
        }
    }

    private String resolveIncomingTraceId(HttpServletRequest request) {
        String requestId = request.getHeader(TraceContext.REQUEST_ID_HEADER_NAME);
        if (TraceContext.isAcceptableTraceId(requestId)) {
            return requestId;
        }
        String traceId = request.getHeader(TraceContext.HEADER_NAME);
        return TraceContext.isAcceptableTraceId(traceId) ? traceId : null;
    }
}

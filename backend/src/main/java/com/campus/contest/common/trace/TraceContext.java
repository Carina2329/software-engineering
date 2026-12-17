package com.campus.contest.common.trace;

import org.slf4j.MDC;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 当前请求的 trace ID 上下文。
 */
public final class TraceContext {

    public static final String MDC_KEY = "traceId";
    public static final String HEADER_NAME = "X-Trace-Id";
    public static final String REQUEST_ID_HEADER_NAME = "X-Request-ID";

    private static final Pattern TRACE_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9_-]{16,64}");

    private TraceContext() {
    }

    public static String currentTraceId() {
        return MDC.get(MDC_KEY);
    }

    public static String startTrace() {
        return startTrace(null);
    }

    public static String startTrace(String candidate) {
        String traceId = isAcceptableTraceId(candidate) ? candidate.trim() : generateTraceId();
        MDC.put(MDC_KEY, traceId);
        return traceId;
    }

    public static boolean isAcceptableTraceId(String candidate) {
        return candidate != null && TRACE_ID_PATTERN.matcher(candidate.trim()).matches();
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    private static String generateTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}

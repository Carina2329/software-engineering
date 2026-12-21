package com.campus.contest.common.trace;

import org.slf4j.MDC;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 当前线程请求的 trace ID 上下文。
 *
 * <p>trace ID 在请求进入时由 {@link TraceIdFilter} 创建，并写入 SLF4J MDC 的 {@code traceId}。
 * 之后所有日志格式、统一响应体 {@code Result.trace_id}、操作日志和审计记录都从同一处读取，
 * 从而把一次 HTTP 请求对应的应用日志、异常日志和操作日志串起来。</p>
 *
 * <p>MDC 是线程局部状态，请求结束后必须由过滤器在 finally 中 {@link #clear()}，
 * 防止线程池复用线程时把上一个请求的 trace ID 带给下一个请求。异步线程不会自动继承 MDC，
 * 若将来引入跨线程处理，需要显式传递 trace ID。</p>
 */
public final class TraceContext {

    /** Logback pattern 读取的 MDC 字段名。 */
    public static final String MDC_KEY = "traceId";
    /** 对外返回给浏览器和调用方的标准追踪响应头。 */
    public static final String HEADER_NAME = "X-Trace-Id";
    /** 兼容网关和 HTTP 客户端习惯的请求/响应头；由部署网关覆盖，禁止客户端伪造。 */
    public static final String REQUEST_ID_HEADER_NAME = "X-Request-ID";

    /**
     * 允许复用或生成的 trace ID 格式：16～64 位字母、数字、下划线或短横线。
     *
     * <p>限制长度和字符集可以避免把请求头中的日志换行、控制字符或超长文本注入日志。</p>
     */
    private static final Pattern TRACE_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9_-]{16,64}");

    private TraceContext() {
        // 纯静态上下文工具类，禁止实例化；状态存放在当前线程的 SLF4J MDC 中。
    }

    /** 返回当前线程正在处理的请求 trace ID；非 Web 线程返回 null。 */
    public static String currentTraceId() {
        return MDC.get(MDC_KEY);
    }

    /** 无候选值时生成新的服务端 trace ID。 */
    public static String startTrace() {
        return startTrace(null);
    }

    /**
     * 初始化当前线程的 trace ID。
     *
     * <p>只有可信代理传入且格式合法的候选值才会复用；其他任何缺失、非法值都会生成新的
     * 128 位随机 UUID（去掉短横线）。返回值同时供响应头使用。</p>
     */
    public static String startTrace(String candidate) {
        String traceId = isAcceptableTraceId(candidate) ? candidate.trim() : generateTraceId();
        MDC.put(MDC_KEY, traceId);
        return traceId;
    }

    /** 校验候选 trace ID，防止超长、控制字符和日志注入。 */
    public static boolean isAcceptableTraceId(String candidate) {
        return candidate != null && TRACE_ID_PATTERN.matcher(candidate.trim()).matches();
    }

    /** 清理当前线程 MDC，必须在每个请求的 finally 块调用。 */
    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    /** 生成 32 位十六进制随机 ID；UUID 的随机性足够区分本系统的单次请求。 */
    private static String generateTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}

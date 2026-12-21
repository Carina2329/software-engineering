package com.campus.contest.common.trace;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 客户端 IP 的统一解析器。
 *
 * <p>操作日志和认证限流都依赖客户端 IP，但直接由 Servlet 读取的 remoteAddr 在反向代理后
 * 只会是代理地址。该工具只有在明确启用 {@code trust-proxy-headers} 时才接受 Nginx 写入的
 * {@code X-Real-IP}；直连后端场景忽略该头，防止客户端伪造 IP。</p>
 *
 * <p>返回前会限制长度（IPv6 最大 45 个字符）并过滤空白、控制字符和逗号，避免把任意头部文本
 * 带入日志字段。无法解析时回退到 {@code request.getRemoteAddr()}。</p>
 */
public final class ClientIpResolver {

    private static final String REAL_IP_HEADER = "X-Real-IP";
    private static final int MAX_IP_LENGTH = 45;

    private final boolean trustProxyHeaders;

    /**
     * @param trustProxyHeaders 是否信任代理层写入的 X-Real-IP
     */
    public ClientIpResolver(boolean trustProxyHeaders) {
        this.trustProxyHeaders = trustProxyHeaders;
    }

    /**
     * 解析当前请求的客户端 IP。
     *
     * <p>可信代理场景优先使用 X-Real-IP；头缺失、非法或不可信时回退到连接对端地址。
     * 这里的 X-Real-IP 由 Nginx 覆盖写入，不拼接客户端可伪造的 X-Forwarded-For 链。</p>
     */
    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        if (trustProxyHeaders) {
            String realIp = normalize(request.getHeader(REAL_IP_HEADER));
            if (realIp != null) {
                return realIp;
            }
        }
        return normalize(request.getRemoteAddr());
    }

    /** 只接受非空、长度合理且不含空白/控制字符/逗号的地址文本。 */
    private String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_IP_LENGTH) {
            return null;
        }
        for (int index = 0; index < trimmed.length(); index++) {
            char current = trimmed.charAt(index);
            if (Character.isWhitespace(current)
                    || Character.isISOControl(current)
                    || current == ',') {
                return null;
            }
        }
        return trimmed;
    }
}

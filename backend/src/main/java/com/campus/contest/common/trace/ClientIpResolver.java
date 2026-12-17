package com.campus.contest.common.trace;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 统一解析客户端 IP；只有开启可信代理时才接受 Nginx 写入的 X-Real-IP。
 */
public final class ClientIpResolver {

    private static final String REAL_IP_HEADER = "X-Real-IP";
    private static final int MAX_IP_LENGTH = 45;

    private final boolean trustProxyHeaders;

    public ClientIpResolver(boolean trustProxyHeaders) {
        this.trustProxyHeaders = trustProxyHeaders;
    }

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

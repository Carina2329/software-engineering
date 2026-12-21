package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * 数字大屏 WebSocket 一次性连接票据响应对象。
 *
 * <p>票据为随机生成的一次性凭证，过期时间按业务时区带偏移量输出，格式为
 * {@code yyyy-MM-dd'T'HH:mm:ssXXX}。</p>
 */
public record DashboardTicketVO(
        /** 一次性连接票据字符串，用于 WebSocket 握手查询参数。 */
        String ticket,
        /** 票据过期时间，带时区偏移量。 */
        @JsonProperty("expires_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime expiresAt
) {
}

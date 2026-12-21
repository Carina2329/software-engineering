package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * 数字大屏 WebSocket 消息统一信封。
 *
 * <p>所有服务端推送消息都使用同一结构：消息类型 {@code type}、协议版本
 * {@code version}、生成时间 {@code generated_at} 和泛型数据载荷 {@code data}。
 * 当前协议版本固定为 1，类型包括连接确认 {@code CONNECTED} 与总览快照
 * {@code DASHBOARD_OVERVIEW}。</p>
 *
 * @param <T> 消息数据载荷类型
 */
public record DashboardWebSocketMessage<T>(
        /** 消息类型，例如 CONNECTED 或 DASHBOARD_OVERVIEW。 */
        String type,
        /** 消息协议版本号。 */
        int version,
        /** 消息生成时间，按业务时区带偏移量输出。 */
        @JsonProperty("generated_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime generatedAt,
        /** 消息数据载荷，连接确认消息为 null。 */
        T data
) {
    /**
     * 构造连接确认消息。
     *
     * <p>连接通过全部校验并登记后发送，载荷为 null，仅通知客户端连接已建立。</p>
     */
    public static DashboardWebSocketMessage<Object> connected(OffsetDateTime generatedAt) {
        return new DashboardWebSocketMessage<>("CONNECTED", 1, generatedAt, null);
    }

    /**
     * 构造总览快照广播消息。
     *
     * <p>消息生成时间复用快照自身的生成时间，保证消息时间与数据时间一致。</p>
     */
    public static DashboardWebSocketMessage<DashboardOverviewVO> overview(DashboardOverviewVO overview) {
        return new DashboardWebSocketMessage<>(
                "DASHBOARD_OVERVIEW",
                1,
                overview.generatedAt(),
                overview
        );
    }
}

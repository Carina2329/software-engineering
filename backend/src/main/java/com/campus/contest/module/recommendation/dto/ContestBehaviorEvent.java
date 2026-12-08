package com.campus.contest.module.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 写入 Kafka 的标准化竞赛浏览事件。
 *
 * <p>该对象是后端业务和 Flink 作业之间的冻结契约。所有字段都必须保持 JSON
 * 名称稳定，否则生产端和流作业会在运行时出现“能写入但不能消费”的兼容问题。</p>
 */
public record ContestBehaviorEvent(
        /** 同一次浏览在重试时保持不变，用于上报层和 Flink 消费侧去重。 */
        @JsonProperty("event_id") String eventId,
        /** 第一版只允许 contest_detail_viewed。 */
        @JsonProperty("event_type") String eventType,
        /** 登录用户 ID；同时作为 Kafka 消息 key，使同一用户事件保持分区内顺序。 */
        @JsonProperty("user_id") String userId,
        /** 被浏览的竞赛系列 ID，用于校验可见性并写入最近浏览系列。 */
        @JsonProperty("contest_id") String contestId,
        /** 服务端从竞赛主档补全的分类；未分类竞赛的事件会被 Flink 丢弃。 */
        String category,
        /** 客户端参考时间，仅用于诊断，不作为窗口事件时间。 */
        @JsonProperty("client_ts") String clientTs,
        /**
         * 服务端生成的 ISO-8601 带时区偏移字符串。
         *
         * <p>必须保持字符串格式。Spring 若把它序列化成数字 epoch，
         * Flink 的事件时间反序列化会失败并丢弃事件。</p>
         */
        @JsonProperty("occurred_at") String occurredAt
) {
}

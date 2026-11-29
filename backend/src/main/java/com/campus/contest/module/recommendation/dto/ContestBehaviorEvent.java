package com.campus.contest.module.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Kafka 学生行为事件。字段口径由 recommendation-contract 冻结，
 * category 允许为空，表示该竞赛系列尚未分类。
 */
public record ContestBehaviorEvent(
        @JsonProperty("event_id") String eventId,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("user_id") String userId,
        @JsonProperty("contest_id") String contestId,
        String category,
        @JsonProperty("client_ts") String clientTs,
        /** ISO-8601 带时区偏移字符串，Flink 事件时间解析依赖此格式。 */
        @JsonProperty("occurred_at") String occurredAt
) {
}

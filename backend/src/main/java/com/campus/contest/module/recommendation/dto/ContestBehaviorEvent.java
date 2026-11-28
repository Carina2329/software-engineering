package com.campus.contest.module.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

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
        @JsonProperty("occurred_at") OffsetDateTime occurredAt
) {
}

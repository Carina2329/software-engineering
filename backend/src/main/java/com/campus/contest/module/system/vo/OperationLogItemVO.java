package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * EP-010 操作日志列表项。
 */
public record OperationLogItemVO(
        String id,
        @JsonProperty("user_id") String userId,
        String module,
        String operation,
        String result,
        @JsonProperty("request_uri") String requestUri,
        @JsonProperty("trace_id") String traceId,
        @JsonProperty("duration_ms") Integer durationMs,
        @JsonProperty("created_at") OffsetDateTime createdAt
) {
}

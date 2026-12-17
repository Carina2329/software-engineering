package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * EP-122 操作日志详情。
 */
public record OperationLogDetailVO(
        String id,
        @JsonProperty("user_id") String userId,
        String module,
        String operation,
        String result,
        @JsonProperty("request_uri") String requestUri,
        @JsonProperty("request_method") String requestMethod,
        String ip,
        @JsonProperty("duration_ms") Integer durationMs,
        @JsonProperty("trace_id") String traceId,
        String params,
        @JsonProperty("created_at") OffsetDateTime createdAt
) {
}

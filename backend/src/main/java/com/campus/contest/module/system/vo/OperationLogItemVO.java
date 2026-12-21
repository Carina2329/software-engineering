package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * EP-010 操作日志列表项。
 *
 * <p>列表只返回排查所需的摘要字段，刻意不返回 params，减少大字段传输和敏感内容暴露面；
 * 需要查看参数时由 EP-122 详情接口按条加载并二次脱敏。</p>
 */
public record OperationLogItemVO(
        /** 日志主键，JSON 中以字符串传输以避免 JavaScript 大整数精度丢失。 */
        String id,
        /** 操作人 ID；匿名操作可为 null。 */
        @JsonProperty("user_id") String userId,
        /** 业务模块编码。 */
        String module,
        /** 操作编码。 */
        String operation,
        /** SUCCESS 或数字错误码。 */
        String result,
        /** 请求路径。 */
        @JsonProperty("request_uri") String requestUri,
        /** 与响应头一致的请求追踪号。 */
        @JsonProperty("trace_id") String traceId,
        /** 业务方法耗时，单位毫秒。 */
        @JsonProperty("duration_ms") Integer durationMs,
        /** 带上海时区的创建时间。 */
        @JsonProperty("created_at") OffsetDateTime createdAt
) {
}

package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * EP-122 操作日志详情。
 *
 * <p>相比列表项增加请求方法、客户端 IP 和脱敏后的参数内容。params 在输出前由服务层再次
 * 经过 LogSanitizer，前端只做只读展示，不把该字符串当作可执行代码或安全可信输入。</p>
 */
public record OperationLogDetailVO(
        /** 日志主键，字符串形式返回。 */
        String id,
        /** 操作人 ID，匿名操作可为 null。 */
        @JsonProperty("user_id") String userId,
        /** 业务模块编码。 */
        String module,
        /** 操作编码。 */
        String operation,
        /** SUCCESS 或数字错误码。 */
        String result,
        /** 不含查询参数的请求路径。 */
        @JsonProperty("request_uri") String requestUri,
        /** HTTP 方法。 */
        @JsonProperty("request_method") String requestMethod,
        /** 解析后的客户端 IP。 */
        String ip,
        /** 请求耗时毫秒。 */
        @JsonProperty("duration_ms") Integer durationMs,
        /** 请求级追踪号。 */
        @JsonProperty("trace_id") String traceId,
        /** 已脱敏并用 pretty JSON 展示的参数摘要。 */
        String params,
        /** 上海时区下的日志创建时间。 */
        @JsonProperty("created_at") OffsetDateTime createdAt
) {
}

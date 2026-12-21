package com.campus.contest.recommendation.stream.event;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * 兼容读取推荐事件中的业务日期时间。
 *
 * <p>正常契约要求带时区偏移的 ISO-8601 字符串，例如
 * {@code 2026-12-01T11:00:00+08:00}。为了兼容历史测试数据，这里也接受不带时区的
 * {@link LocalDateTime}，并按上海业务时区解释。数字 epoch 不会进入此反序列化器，
 * 一旦上游把字段序列化成数字，事件会被判为非法，这是此前真实联调发现过的兼容问题。</p>
 */
public class BusinessDateTimeDeserializer extends JsonDeserializer<OffsetDateTime> {

    /** 无时区历史数据统一解释为上海业务时区。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    /** 优先按带偏移时间解析，失败后再尝试按上海本地时间解析。 */
    @Override
    public OffsetDateTime deserialize(
            JsonParser parser,
            DeserializationContext context
    ) throws IOException {
        String value = parser.getValueAsString();
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        try {
            return OffsetDateTime.parse(normalized);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(normalized).atZone(BUSINESS_ZONE).toOffsetDateTime();
            } catch (DateTimeParseException exception) {
                return (OffsetDateTime) context.handleWeirdStringValue(
                        OffsetDateTime.class,
                        normalized,
                        "occurred_at must be an ISO date-time"
                );
            }
        }
    }
}

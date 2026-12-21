package com.campus.contest.recommendation.stream.event;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证 Kafka 行为事件的字段映射、时间时区、字段清洗和坏数据隔离策略。 */
class BehaviorEventKafkaDeserializerTest {

    /** 被测反序列化器；多数用例直接调用包可见的 deserializeValue 便于断言。 */
    private final BehaviorEventKafkaDeserializer deserializer =
            new BehaviorEventKafkaDeserializer();

    /** 标准 snake_case 事件应映射成功，去空白并忽略契约外字段。 */
    @Test
    void parsesServerCompletedSnakeCaseEvent() throws Exception {
        BehaviorEvent event = deserialize("{"
                + "\"event_id\":\" event-1 \","
                + "\"user_id\":101,"
                + "\"event_type\":\"contest_detail_viewed\","
                + "\"contest_id\":\"8\","
                + "\"category\":\" MATH_MODELING \","
                + "\"occurred_at\":\"2026-11-28T18:30:00+08:00\","
                + "\"unexpected\":\"ignored\""
                + "}");

        assertThat(event).isNotNull();
        assertThat(event.getEventId()).isEqualTo("event-1");
        assertThat(event.getUserId()).isEqualTo("101");
        assertThat(event.getContestId()).isEqualTo("8");
        assertThat(event.getCategory()).isEqualTo("MATH_MODELING");
        assertThat(event.getOccurredAt().toInstant().toString())
                .isEqualTo("2026-11-28T10:30:00Z");
    }

    /** 第一版不认识的事件类型应被丢弃，不进入窗口。 */
    @Test
    void dropsUnsupportedEventType() throws Exception {
        assertThat(deserialize(eventJson(
                "event-2",
                "101",
                "contest_clicked",
                "MATH_MODELING"
        ))).isNull();
    }

    /** 单条坏 JSON 只丢弃自身，不能抛出异常拖垮整个 Flink 作业。 */
    @Test
    void dropsMalformedJsonWithoutFailingTheJob() throws Exception {
        assertThat(deserialize("{")).isNull();
    }

    /** 历史数据缺少时区偏移时按 Asia/Shanghai 解释。 */
    @Test
    void interpretsOffsetlessServerTimeAsShanghaiTime() throws Exception {
        BehaviorEvent event = deserialize(eventJson(
                "event-local",
                "101",
                "contest_detail_viewed",
                "MATH_MODELING",
                "2026-11-28T18:30:00"
        ));

        assertThat(event).isNotNull();
        assertThat(event.getOccurredAt().toInstant().toString())
                .isEqualTo("2026-11-28T10:30:00Z");
    }

    /** 缺少分类无法形成“用户×分类”特征，因此判定为无效事件。 */
    @Test
    void dropsEventWithoutCategory() throws Exception {
        assertThat(deserialize("{"
                + "\"event_id\":\"event-3\","
                + "\"user_id\":\"101\","
                + "\"event_type\":\"contest_detail_viewed\","
                + "\"contest_id\":\"8\","
                + "\"occurred_at\":\"2026-11-28T18:30:00+08:00\""
                + "}")).isNull();
    }

    /** 测试辅助：把 JSON 字节交给被测方法。 */
    private BehaviorEvent deserialize(String json) throws Exception {
        return deserializer.deserializeValue(json.getBytes(StandardCharsets.UTF_8));
    }

    /** 测试辅助：快速构造使用默认时间的合法事件 JSON。 */
    private String eventJson(
            String eventId,
            String userId,
            String eventType,
            String category
    ) {
        return eventJson(
                eventId,
                userId,
                eventType,
                category,
                "2026-11-28T18:30:00+08:00"
        );
    }

    /** 测试辅助：完整构造可覆盖 occurred_at 的事件 JSON。 */
    private String eventJson(
            String eventId,
            String userId,
            String eventType,
            String category,
            String occurredAt
    ) {
        return "{"
                + "\"event_id\":\"" + eventId + "\","
                + "\"user_id\":\"" + userId + "\","
                + "\"event_type\":\"" + eventType + "\","
                + "\"contest_id\":\"8\","
                + "\"category\":\"" + category + "\","
                + "\"occurred_at\":\"" + occurredAt + "\""
                + "}";
    }
}

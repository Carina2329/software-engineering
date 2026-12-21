package com.campus.contest.recommendation.stream.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.Serializable;
import java.time.OffsetDateTime;

/**
 * Flink 消费的标准化行为事件。
 *
 * <p>该类与后端 {@code ContestBehaviorEvent} 的 JSON 字段一一对应，但属于流
 * 作业自己的边界模型。解析后先验证必要字段，再进入 Redis 去重和窗口计算。</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class BehaviorEvent implements Serializable {

    /** Flink POJO 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 当前第一版唯一支持的业务事件类型：浏览竞赛详情。 */
    public static final String CONTEST_DETAIL_VIEWED = "contest_detail_viewed";

    /** 同一次逻辑浏览在重试时保持不变的幂等 ID。 */
    @JsonProperty("event_id")
    private String eventId;

    /** 登录用户 ID，用于按用户、分类分组。 */
    @JsonProperty("user_id")
    private String userId;

    /** 第一版只处理 contest_detail_viewed。 */
    @JsonProperty("event_type")
    private String eventType;

    /** 被浏览的竞赛系列 ID。 */
    @JsonProperty("contest_id")
    private String contestId;

    /** 服务端从竞赛主档补全的分类编码。 */
    @JsonProperty("category")
    private String category;

    /** 服务端生成的事件时间，是窗口和 watermark 的时间依据。 */
    @JsonProperty("occurred_at")
    @JsonDeserialize(using = BusinessDateTimeDeserializer.class)
    private OffsetDateTime occurredAt;

    /** 默认构造器供 Jackson 反序列化使用。 */
    public BehaviorEvent() {
    }

    /** 创建完整事件，主要用于测试和算子内部构造最小事件。 */
    public BehaviorEvent(
            String eventId,
            String userId,
            String eventType,
            String contestId,
            String category,
            OffsetDateTime occurredAt
    ) {
        this.eventId = eventId;
        this.userId = userId;
        this.eventType = eventType;
        this.contestId = contestId;
        this.category = category;
        this.occurredAt = occurredAt;
    }

    /**
     * 判断事件是否具备进入实时计算的最小字段。
     *
     * <p>分类为空时事件会被判定为无效，因为第一版特征是“用户 × 分类”浏览次数，
     * 缺少分类就没有可计算的目标。未知事件类型同样不进窗口。</p>
     */
    /** 判断字段是否足够参与计算：event_id、user_id、类型、contest_id、category 和时间都不能缺。 */
    public boolean isValid() {
        return hasText(eventId)
                && hasText(userId)
                && CONTEST_DETAIL_VIEWED.equals(eventType)
                && hasText(contestId)
                && hasText(category)
                && occurredAt != null;
    }

    /** 将带时区的发生时间转换为 Flink timestamp assigner 使用的 epoch 毫秒。 */
    public long occurredAtMillis() {
        return occurredAt.toInstant().toEpochMilli();
    }

    /** 判断字符串是否有实际内容。 */
    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** 返回事件幂等 ID。 */
    public String getEventId() {
        return eventId;
    }

    /** 设置事件幂等 ID。 */
    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    /** 返回用户 ID。 */
    public String getUserId() {
        return userId;
    }

    /** 设置用户 ID。 */
    public void setUserId(String userId) {
        this.userId = userId;
    }

    /** 返回事件类型。 */
    public String getEventType() {
        return eventType;
    }

    /** 设置事件类型。 */
    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    /** 返回被浏览竞赛 ID。 */
    public String getContestId() {
        return contestId;
    }

    /** 设置被浏览竞赛 ID。 */
    public void setContestId(String contestId) {
        this.contestId = contestId;
    }

    /** 返回竞赛分类编码。 */
    public String getCategory() {
        return category;
    }

    /** 设置竞赛分类编码。 */
    public void setCategory(String category) {
        this.category = category;
    }

    /** 返回带时区的业务发生时间。 */
    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    /** 设置业务发生时间。 */
    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}

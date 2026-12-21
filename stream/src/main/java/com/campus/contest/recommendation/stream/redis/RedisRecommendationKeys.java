package com.campus.contest.recommendation.stream.redis;

import java.time.Instant;

/**
 * 实时推荐 Redis 键和窗口 field 的唯一编码入口。
 *
 * <p>生产 Flink、测试和后端读取必须遵守相同格式。尤其不能把窗口 field 从
 * epoch 秒改成毫秒或结束时间，否则后端会把它当成无效时间桶而忽略。</p>
 */
public final class RedisRecommendationKeys {

    /** 消费去重记录保留 8 天，比 7 天偏好窗口多 1 天。 */
    public static final int DEDUP_TTL_DAYS = 8;
    /** 分类 Hash 的兜底 TTL；真实统计窗口仍由后端按 7 天过滤。 */
    public static final int PREFERENCE_TTL_DAYS = 8;

    /** 常量工具类禁止实例化，避免外部误改键格式。 */
    private RedisRecommendationKeys() {
    }

    /** Flink 消费侧事件去重键，与后端上报状态键完全分离。 */
    public static String dedup(String eventId) {
        return "rec:flink:dedup:" + eventId;
    }

    /** 某个用户某个分类的窗口桶 Hash。 */
    public static String userCategory(String userId, String category) {
        return "rec:user:" + userId + ":cat:" + category;
    }

    /**
     * Redis Hash field 固定为 5 分钟窗口起点的 UTC epoch 秒。
     * 后端推荐读取逻辑使用完全相同的编码。
     */
    public static String bucketField(long windowStartEpochSecond) {
        return Long.toString(windowStartEpochSecond);
    }

    /** 把 Instant 窗口起点转成 Redis field 的 epoch 秒字符串。 */
    public static String bucketField(Instant windowStart) {
        return bucketField(windowStart.getEpochSecond());
    }
}

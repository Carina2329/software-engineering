package com.campus.contest.recommendation.stream.redis;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** 锁定前后端共享的 Redis 键格式和窗口 field 编码，防止契约漂移。 */
class RedisRecommendationKeysTest {

    /** 去重键和用户分类 Hash 键必须保持冻结格式。 */
    @Test
    void usesFrozenKeyPatterns() {
        assertThat(RedisRecommendationKeys.dedup("event-1"))
                .isEqualTo("rec:flink:dedup:event-1");
        assertThat(RedisRecommendationKeys.userCategory("101", "MATH_MODELING"))
                .isEqualTo("rec:user:101:cat:MATH_MODELING");
    }

    /** 窗口 field 必须是 UTC epoch 秒，而不是毫秒。 */
    @Test
    void encodesWindowAsUtcEpochSecond() {
        assertThat(RedisRecommendationKeys.bucketField(
                Instant.parse("2026-11-28T10:30:00Z")
        )).isEqualTo("1795861800");
    }
}

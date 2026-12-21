package com.campus.contest.recommendation.stream.redis;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 Redis 去重验证。
 *
 * <p>使用随机 event_id，并只删除本次测试创建的 Key；禁止 FLUSHDB，避免影响
 * 同一 Redis 实例中的现有数据。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_RECOMMENDATION_REDIS_TESTS", matches = "true")
class RedisEventDeduplicatorIntegrationTest {

    /** 真实 Redis 中首次 SET NX 成功、第二次失败，且 8 天 TTL 生效；finally 只删除本次随机键。 */
    @Test
    void firstClaimSucceedsSecondClaimIsRejectedAndKeyExpires() {
        RedisConnectionSettings settings = settings();
        JedisPool pool = RedisClients.createPool(settings);
        String eventId = "dedup-it-" + UUID.randomUUID().toString().replace("-", "");
        String key = RedisRecommendationKeys.dedup(eventId);

        try {
            RedisEventDeduplicator deduplicator = new RedisEventDeduplicator(pool);

            assertThat(deduplicator.tryClaim(eventId)).isTrue();
            assertThat(deduplicator.tryClaim(eventId)).isFalse();

            try (Jedis jedis = pool.getResource()) {
                assertThat(jedis.get(key)).isEqualTo("1");
                long expectedTtl = RedisRecommendationKeys.DEDUP_TTL_DAYS * 24L * 60L * 60L;
                assertThat(jedis.ttl(key))
                        .isGreaterThan(expectedTtl - 60L)
                        .isLessThanOrEqualTo(expectedTtl);
            }
        } finally {
            try (Jedis jedis = pool.getResource()) {
                jedis.del(key);
            } finally {
                pool.close();
            }
        }
    }

    /** 从测试进程环境构造 Redis 连接配置。 */
    private RedisConnectionSettings settings() {
        return new RedisConnectionSettings(
                System.getenv().getOrDefault("REDIS_HOST", "127.0.0.1"),
                Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379")),
                System.getenv("REDIS_PASSWORD"),
                Integer.parseInt(System.getenv().getOrDefault("REDIS_DATABASE", "0"))
        );
    }
}

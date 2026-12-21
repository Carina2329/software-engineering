package com.campus.contest.recommendation.stream.redis;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.params.SetParams;

/**
 * 使用 Redis SET NX EX 实现消费侧事件去重。
 *
 * <p>TTL 设置为 8 天，比第一版 7 天偏好窗口多保留 1 天，覆盖正常重放和少量
 * 延迟。TTL 过期后 Redis 不再拥有该事件的历史，因此它不是永久幂等保证；
 * Kafka 的保留期也有限，超出保留范围的数据不能重放。</p>
 */
public final class RedisEventDeduplicator {

    /** 8 天换算成秒；覆盖 7 天偏好统计窗口并多留 1 天缓冲。 */
    private static final long DEDUP_TTL_SECONDS =
            (long) RedisRecommendationKeys.DEDUP_TTL_DAYS * 24L * 60L * 60L;

    /** 当前 TaskManager 算子实例使用的连接池。 */
    private final JedisPool pool;

    /** 注入连接池；生产由算子 open() 创建，测试可注入隔离 Redis 池。 */
    public RedisEventDeduplicator(JedisPool pool) {
        this.pool = pool;
    }

    /**
     * 尝试占用事件 ID。
     *
     * @return true 表示这是当前 Redis 去重周期内第一次成功占用，应继续进入窗口；
     *         false 表示已有消费者处理过该 ID，应当丢弃本条重复消息
     */
    public boolean tryClaim(String eventId) {
        try (Jedis jedis = pool.getResource()) {
            String result = jedis.set(
                    RedisRecommendationKeys.dedup(eventId),
                    "1",
                    SetParams.setParams().nx().ex(DEDUP_TTL_SECONDS)
            );
            return "OK".equalsIgnoreCase(result);
        }
    }
}

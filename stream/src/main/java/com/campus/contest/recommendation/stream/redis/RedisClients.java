package com.campus.contest.recommendation.stream.redis;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

/**
 * Flink 作业专用 Jedis 连接池工厂。
 *
 * <p>每个有状态算子实例只创建自己的连接池，不跨 TaskManager 共享 Java 对象。
 * 连接池参数刻意保持较小，符合课程项目单机部署规模；生产环境应根据并行度和
 * Redis 服务端连接上限重新压测。</p>
 */
public final class RedisClients {

    /** 工具类禁止实例化。 */
    private RedisClients() {
    }

    /**
     * 创建带连接探活的固定大小连接池。
     *
     * <p>testOnBorrow 防止 Flink 长时间运行后继续拿到已经失效的空闲连接。</p>
     */
    public static JedisPool createPool(RedisConnectionSettings settings) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(8);
        poolConfig.setMaxIdle(8);
        poolConfig.setMinIdle(1);
        poolConfig.setTestOnBorrow(true);
        return new JedisPool(
                poolConfig,
                settings.getHost(),
                settings.getPort(),
                3000,
                settings.getPassword(),
                settings.getDatabase()
        );
    }
}

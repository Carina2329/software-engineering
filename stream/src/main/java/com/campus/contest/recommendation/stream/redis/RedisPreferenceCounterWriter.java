package com.campus.contest.recommendation.stream.redis;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.time.Clock;
import java.util.Arrays;
import java.util.Collections;

/**
 * 把一个已完成窗口的浏览次数写入用户分类 Hash。
 *
 * <p>Redis 结构为 {@code rec:user:{uid}:cat:{category}}，field 是窗口起点的 UTC
 * epoch 秒，value 是该窗口内的浏览次数。后端按相同 field 编码读取，因此这里
 * 不能改成窗口结束时间或毫秒。</p>
 */
public final class RedisPreferenceCounterWriter implements AutoCloseable {

    /**
     * Lua 脚本参数约定：KEYS[1] 是用户分类 Hash；ARGV[1] 是窗口起点 field，
     * ARGV[2] 是写入计数，ARGV[3] 是最早保留的 epoch 秒，ARGV[4] 是 TTL 秒。
     *
     * <p>Lua 在 Redis 服务端一次执行完 HKEYS/HDEL/HGET/HSET/EXPIRE，因此 Flink
     * 重放同一窗口时不会出现“先删旧数据、再还没写入”的中间态。</p>
     */
    /*
     * 清理旧桶和写入窗口计数在一个 Lua 脚本里原子完成：
     * 1. 删除早于截止时间的 field，TTL 只做兜底，不能替代实际窗口过滤；
     * 2. 同一个窗口重放时只保留更大的计数，避免从 checkpoint 重放后把已完整
     *    写入的窗口结果意外缩小；
     * 3. 每次写入刷新 8 天 TTL，避免用户停止浏览后键永久残留。
     */
    static final String UPDATE_SCRIPT =
            "local fields = redis.call('HKEYS', KEYS[1]) "
                    + "local cutoff = tonumber(ARGV[3]) "
                    + "for _, field in ipairs(fields) do "
                    + "  local bucket = tonumber(field) "
                    + "  if bucket and bucket < cutoff then "
                    + "    redis.call('HDEL', KEYS[1], field) "
                    + "  end "
                    + "end "
                    + "local current = redis.call('HGET', KEYS[1], ARGV[1]) "
                    + "local currentCount = tonumber(current) or -1 "
                    + "if tonumber(ARGV[2]) > currentCount then "
                    + "  redis.call('HSET', KEYS[1], ARGV[1], ARGV[2]) "
                    + "end "
                    + "redis.call('EXPIRE', KEYS[1], ARGV[4]) "
                    + "return 1";

    /** 一天的秒数。 */
    private static final long DAY_SECONDS = 24L * 60L * 60L;
    /** 偏好 Hash 的兜底过期时间，单位秒。 */
    private static final long PREFERENCE_TTL_SECONDS =
            (long) RedisRecommendationKeys.PREFERENCE_TTL_DAYS * DAY_SECONDS;

    /** 实际写入 Redis 的连接池。 */
    private final JedisPool pool;
    /** 特征保留天数，用于计算清理截止点。 */
    private final int retentionDays;
    /** 可注入时钟，测试中用于稳定验证旧桶清理。 */
    private final Clock clock;

    /** 生产构造器：按运行配置创建独立 Jedis 连接池。 */
    public RedisPreferenceCounterWriter(
            RedisConnectionSettings settings,
            int retentionDays,
            Clock clock
    ) {
        this(RedisClients.createPool(settings), retentionDays, clock);
    }

    /** 测试可注入连接池和固定时钟，构造时校验保留天数。 */
    RedisPreferenceCounterWriter(JedisPool pool, int retentionDays, Clock clock) {
        if (retentionDays <= 0) {
            throw new IllegalArgumentException("retention days must be > 0");
        }
        this.pool = pool;
        this.retentionDays = retentionDays;
        this.clock = clock;
    }

    /**
     * 原子写入某个分类窗口的最终计数。
     *
     * @param userId 用户 ID，会拼入 Flink 的分类窗口 Redis 键
     * @param category 竞赛分类编码
     * @param windowStartEpochSecond 窗口起点 UTC epoch 秒
     * @param viewCount 去重后的事件数量
     */
    public void write(
            String userId,
            String category,
            long windowStartEpochSecond,
            long viewCount
    ) {
        if (viewCount < 0) {
            throw new IllegalArgumentException("view count must be >= 0");
        }
        // 截止时间同样使用 UTC epoch 秒，与 Hash field 可以直接比较。
        long cutoff = clock.instant().getEpochSecond()
                - (long) retentionDays * DAY_SECONDS;
        try (Jedis jedis = pool.getResource()) {
            jedis.eval(
                    UPDATE_SCRIPT,
                    Collections.singletonList(
                            RedisRecommendationKeys.userCategory(userId, category)
                    ),
                    Arrays.asList(
                            RedisRecommendationKeys.bucketField(windowStartEpochSecond),
                            Long.toString(viewCount),
                            Long.toString(cutoff),
                            Long.toString(PREFERENCE_TTL_SECONDS)
                    )
            );
        }
    }

    /** 关闭由本对象持有的 Jedis 连接池。 */
    @Override
    public void close() {
        pool.close();
    }
}

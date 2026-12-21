package com.campus.contest.recommendation.stream.window;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;
import com.campus.contest.recommendation.stream.redis.RedisPreferenceCounterWriter;

import org.apache.flink.configuration.Configuration;
import org.apache.flink.metrics.Counter;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

import java.time.Clock;

/**
 * 在事件时间窗口触发后，把聚合计数写入 Redis。
 *
 * <p>{@link ProcessWindowFunction} 会收到该窗口的完整聚合结果。这个过程只有在
 * watermark 越过窗口结束时间后才发生，因此学生点击后浏览器不会立即看到次数
 * 增加。Redis 写入失败会让 Flink 任务恢复重试，窗口重放由上游去重和 Lua 最大
 * 值保护共同降低重复放大风险。</p>
 */
public class PreferenceRedisWindowFunction
        extends ProcessWindowFunction<
        Long,
        PreferenceWindowResult,
        UserCategoryKey,
        TimeWindow> {

    /** Flink 窗口函数序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 可序列化 Redis 配置，open() 后用来创建 writer。 */
    private final RedisConnectionSettings redisSettings;
    /** 偏好桶保留天数，传给 Redis Lua 清理脚本。 */
    private final int retentionDays;

    /** TaskManager 实例内的实际 Redis 写入器。 */
    private transient RedisPreferenceCounterWriter writer;
    /** Flink 指标：成功写入 Redis 的窗口结果数。 */
    private transient Counter writtenCounter;

    /** 保存可序列化配置，实际连接延迟到算子 open()。 */
    public PreferenceRedisWindowFunction(
            RedisConnectionSettings redisSettings,
            int retentionDays
    ) {
        this.redisSettings = redisSettings;
        this.retentionDays = retentionDays;
    }

    /** 每个 TaskManager 任务实例创建自己的 Redis writer 和写入指标。 */
    @Override
    public void open(Configuration parameters) {
        writer = new RedisPreferenceCounterWriter(
                redisSettings,
                retentionDays,
                Clock.systemUTC()
        );
        writtenCounter = getRuntimeContext()
                .getMetricGroup()
                .counter("recommendation_preference_windows_written");
    }

    /**
     * 写出一个用户、一个分类、一个滚动窗口的最终浏览次数。
     *
     * <p>聚合器输出的 Iterable 在预期情况下只有一个 Long 累加值。窗口起点除以
     * 1000 后转换成 UTC epoch 秒，与后端 PreferenceService 的读取格式保持一致。</p>
     */
    @Override
    public void process(
            UserCategoryKey key,
            Context context,
            Iterable<Long> counts,
            Collector<PreferenceWindowResult> out
    ) {
        long viewCount = counts.iterator().next();
        long windowStart = context.window().getStart() / 1000L;
        long windowEnd = context.window().getEnd() / 1000L;
        writer.write(key.getUserId(), key.getCategory(), windowStart, viewCount);
        writtenCounter.inc();
        out.collect(new PreferenceWindowResult(
                key.getUserId(),
                key.getCategory(),
                windowStart,
                windowEnd,
                viewCount
        ));
    }

    /** 作业停止时释放 Redis 连接池。 */
    @Override
    public void close() {
        if (writer != null) {
            writer.close();
        }
    }
}

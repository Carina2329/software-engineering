package com.campus.contest.recommendation.stream.function;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;
import com.campus.contest.recommendation.stream.event.BehaviorEvent;
import com.campus.contest.recommendation.stream.redis.RedisClients;
import com.campus.contest.recommendation.stream.redis.RedisEventDeduplicator;

import org.apache.flink.configuration.Configuration;
import org.apache.flink.metrics.Counter;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import redis.clients.jedis.JedisPool;

/**
 * 在进入窗口前执行 Kafka 消费侧兜底去重。
 *
 * <p>上游 EP-100 已经尽量通过 pending/sent 状态避免重复，但 Kafka ACK 后、sent
 * 写入前的故障仍可能让相同事件再次进入 Topic。因此流作业必须使用独立
 * {@code rec:flink:dedup:{event_id}} 键再做一次判断。</p>
 */
public class EventDeduplicationProcessFunction
        extends KeyedProcessFunction<String, BehaviorEvent, BehaviorEvent> {

    /** Flink 算子序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 可序列化 Redis 配置，TaskManager 在 open() 中按它创建连接池。 */
    private final RedisConnectionSettings redisSettings;

    /** 运行期连接池，只在当前算子实例内共享。 */
    private transient JedisPool pool;
    /** 消费侧去重器，使用独立 rec:flink:dedup 键。 */
    private transient RedisEventDeduplicator deduplicator;
    /** Flink 指标：从 Kafka 反序列化后进入去重算子的有效事件数。 */
    private transient Counter receivedCounter;
    /** Flink 指标：SET NX 返回失败、被丢弃的重复事件数。 */
    private transient Counter deduplicatedCounter;

    /** 保存可序列化连接配置，实际网络连接必须延迟到 TaskManager open() 再创建。 */
    public EventDeduplicationProcessFunction(RedisConnectionSettings redisSettings) {
        this.redisSettings = redisSettings;
    }

    /**
     * 在 Flink 任务实例上创建 Redis 连接池和运行指标。
     *
     * <p>连接池是 {@code transient} 的，不会被序列化进作业图；TaskManager 分配
     * 到任务后重新创建，这是 Flink 有状态算子常用的资源管理方式。</p>
     */
    @Override
    public void open(Configuration parameters) {
        pool = RedisClients.createPool(redisSettings);
        deduplicator = new RedisEventDeduplicator(pool);
        receivedCounter = getRuntimeContext()
                .getMetricGroup()
                .counter("recommendation_events_received");
        deduplicatedCounter = getRuntimeContext()
                .getMetricGroup()
                .counter("recommendation_events_deduplicated");
    }

    /**
     * 首次声明 event_id 时放行，重复声明时静默丢弃。
     *
     * <p>两个“收到”和“重复”指标只用于运维观察，不参与业务判断。Redis 异常
     * 会向上抛出，触发 Flink checkpoint 恢复，而不是把未知状态当成首次事件。</p>
     */
    @Override
    public void processElement(
            BehaviorEvent value,
            Context context,
            Collector<BehaviorEvent> out
    ) {
        receivedCounter.inc();
        if (deduplicator.tryClaim(value.getEventId())) {
            out.collect(value);
            return;
        }
        deduplicatedCounter.inc();
    }

    /** 任务结束或取消时关闭连接池，避免 TaskManager 泄漏连接。 */
    @Override
    public void close() {
        if (pool != null) {
            pool.close();
        }
    }
}

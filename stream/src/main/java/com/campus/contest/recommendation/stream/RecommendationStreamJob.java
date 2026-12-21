package com.campus.contest.recommendation.stream;

import com.campus.contest.recommendation.stream.config.StreamSettings;
import com.campus.contest.recommendation.stream.event.BehaviorEvent;
import com.campus.contest.recommendation.stream.event.BehaviorEventKafkaDeserializer;
import com.campus.contest.recommendation.stream.function.EventDeduplicationProcessFunction;
import com.campus.contest.recommendation.stream.sink.LateEventLogSink;
import com.campus.contest.recommendation.stream.sink.NoOpSink;
import com.campus.contest.recommendation.stream.window.PreferenceRedisWindowFunction;
import com.campus.contest.recommendation.stream.window.PreferenceWindowResult;
import com.campus.contest.recommendation.stream.window.UserCategoryKey;
import com.campus.contest.recommendation.stream.window.ViewCountAggregate;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.util.OutputTag;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;

import java.time.Duration;
import java.util.Properties;

/**
 * 实时推荐流处理作业的入口。
 *
 * <p>完整数据链路为：Kafka 行为事件 → 按 event_id 做 Redis 消费侧去重 →
 * 按用户和竞赛分类分组 → Flink 事件时间 5 分钟滚动窗口聚合 → 窗口完成后
 * 把结果写入 Redis。后端 EP-101 再读取这些窗口桶计算最近 7 天偏好。</p>
 *
 * <p>这里不会直接访问 MySQL，也不会决定某个学生是否能够报名。行为特征和业务
 * 资格保持分离，避免把数据库中的状态变化误称为“实时行为特征”。</p>
 */
public final class RecommendationStreamJob {

    /** Flink Web UI 和 flink list 中显示的作业名称。 */
    public static final String JOB_NAME = "recommendation-stream";
    /**
     * 超过水位线、无法再进入原窗口的事件侧输出。
     *
     * <p>侧输出接有只读的 LateEventLogSink，用于记录事件元数据和递增指标；
     * 第一版不会自动回补这些超过水位线的数据，也不会因它们中断整个作业。</p>
     */
    public static final OutputTag<BehaviorEvent> LATE_VIEW_EVENTS =
            new OutputTag<BehaviorEvent>("late-contest-detail-views") {
                private static final long serialVersionUID = 1L;
            };

    /** 工具类不允许实例化；作业只能通过 main 启动。 */
    private RecommendationStreamJob() {
    }

    /** 读取运行配置、创建 Flink 执行环境并提交常驻作业。 */
    public static void main(String[] args) throws Exception {
        StreamSettings settings = StreamSettings.fromSystemEnvironment(args);
        StreamExecutionEnvironment environment =
                StreamExecutionEnvironment.getExecutionEnvironment();
        configureEnvironment(environment, settings);
        buildPipeline(environment, settings);
        environment.execute(JOB_NAME);
    }

    /**
     * 构建从 Kafka 到 Redis 的完整计算图。
     *
     * <p>关键顺序不能交换：消费侧去重必须发生在窗口聚合之前，否则 Kafka
     * best-effort 重试形成的重复消息会被重复计数。</p>
     */
    static void buildPipeline(
            StreamExecutionEnvironment environment,
            StreamSettings settings
    ) {
        /*
         * 自动提交 Kafka offset 关闭，并显式声明消费位点只在 Checkpoint 完成后
         * 提交。该选项在 Flink Kafka Connector 中默认就是 true，这里显式写出是
         * 为了固化口径和方便测试，不代表修复了位点不提交的问题。
         */
        KafkaSource<BehaviorEvent> source = KafkaSource.<BehaviorEvent>builder()
                .setBootstrapServers(settings.getKafkaBootstrapServers())
                .setTopics(settings.getKafkaTopic())
                .setGroupId(settings.getKafkaGroupId())
                .setStartingOffsets(
                        OffsetsInitializer.committedOffsets(OffsetResetStrategy.EARLIEST)
                )
                .setProperties(kafkaSourceProperties())
                .setDeserializer(new BehaviorEventKafkaDeserializer())
                .build();

        /*
         * 使用事件发生时间，而不是机器处理时间，保证同一个窗口的结果可重放。
         * 1 分钟 bounded out-of-orderness 允许少量迟到数据；水位线至少越过窗口
         * 结束时间之后，窗口才会真正触发。
         *
         * withIdleness 会排除长期没有数据的分区，避免一个空闲 Kafka 分区永久
         * 拖住所有分区的最小水位线。注意水位线仍由后续事件推进，因此学生刚点击
         * 后前端通常不会立即看到次数增加。
         */
        WatermarkStrategy<BehaviorEvent> watermarks = WatermarkStrategy
                .<BehaviorEvent>forBoundedOutOfOrderness(
                        Duration.ofMinutes(settings.getWatermarkMinutes())
                )
                .withIdleness(Duration.ofSeconds(30))
                .withTimestampAssigner(
                        (event, previousTimestamp) -> event.occurredAtMillis()
                );

        DataStream<BehaviorEvent> events = environment
                .fromSource(source, watermarks, "kafka-contest-behavior")
                .name("kafka-contest-behavior")
                .uid("kafka-contest-behavior");

        /*
         * 以 event_id 为 key 只是让相同 ID 进入同一并行实例。真正“只处理一次”
         * 的判断由 RedisEventDeduplicator 的 SET NX 完成。这里的去重结果与上报层
         * 的 pending/sent 状态使用不同键，不能共用。
         */
        SingleOutputStreamOperator<BehaviorEvent> deduplicated = events
                .keyBy(BehaviorEvent::getEventId)
                .process(new EventDeduplicationProcessFunction(settings.getRedis()))
                .name("redis-event-deduplication")
                .uid("redis-event-deduplication");

        /*
         * 每个用户、每个分类独立开窗，窗口计数表示该 bucket 内发生的有效浏览数。
         * 7 天偏好不是单个 7 天窗口，而是后端汇总最近 7 天内多个已完成
         * 5 分钟桶；这样窗口结果可以持续落 Redis，并随旧桶过期逐步退出统计。
         */
        SingleOutputStreamOperator<PreferenceWindowResult> preferences = deduplicated
                .keyBy(event -> new UserCategoryKey(event.getUserId(), event.getCategory()))
                .window(
                        TumblingEventTimeWindows.of(
                                Time.minutes(settings.getWindowMinutes())
                        )
                )
                .sideOutputLateData(LATE_VIEW_EVENTS)
                .aggregate(
                        new ViewCountAggregate(),
                        new PreferenceRedisWindowFunction(
                                settings.getRedis(),
                                settings.getRetentionDays()
                        )
                )
                .name("five-minute-preference-window")
                .uid("five-minute-preference-window");

        /*
         * 超过 Watermark 的事件仍在 Flink 侧输出中单独分流。这里只记录计数和
         * 非敏感元数据，便于现场观察，不自动回补窗口，也不写入新的消息 Topic。
         */
        preferences
                .getSideOutput(LATE_VIEW_EVENTS)
                .addSink(new LateEventLogSink())
                .name("late-event-log")
                .uid("late-event-log");

        /*
         * 真正副作用已在 PreferenceRedisWindowFunction 中完成。这里添加 NoOpSink
         * 是为了让窗口算子保持数据流末端，便于 Flink 正确调度、监控和 checkpoint。
         */
        preferences
                .addSink(new NoOpSink<PreferenceWindowResult>())
                .name("discard-window-result")
                .uid("discard-window-result");
    }

    /**
     * KafkaSource 的消费位点策略。
     *
     * <p>关闭自动提交，消费位点只在 Checkpoint 完成后提交；同一 Flink 作业故障
     * 重启时可从 Checkpoint 恢复，JobManager/TaskManager 容器重建不会自动恢复
     * 旧作业，仍需按 stream/README.md 手动执行带 {@code -s} 的恢复命令。该属性
     * 在当前离线版本的 Connector 中默认即为 true，显式配置用于测试和答辩说明。</p>
     */
    // 关闭自动提交，并仅在 Checkpoint 成功后提交位点；整体语义仍是 at-least-once。
    static Properties kafkaSourceProperties() {
        Properties properties = new Properties();
        properties.setProperty("enable.auto.commit", "false");
        properties.setProperty("commit.offsets.on.checkpoint", "true");
        properties.setProperty("partition.discovery.interval.ms", "30000");
        return properties;
    }

    /** 配置并行度、checkpoint 频率以及作业取消后保留的外部 checkpoint。 */
    static void configureEnvironment(
            StreamExecutionEnvironment environment,
            StreamSettings settings
    ) {
        environment.setParallelism(settings.getParallelism());
        environment.enableCheckpointing(
                settings.getCheckpointIntervalMs(),
                CheckpointingMode.AT_LEAST_ONCE
        );
        CheckpointConfig checkpointConfig = environment.getCheckpointConfig();
        checkpointConfig.setMinPauseBetweenCheckpoints(5000L);
        checkpointConfig.setCheckpointTimeout(60000L);
        checkpointConfig.setMaxConcurrentCheckpoints(1);
        checkpointConfig.setExternalizedCheckpointCleanup(
                CheckpointConfig.ExternalizedCheckpointCleanup.RETAIN_ON_CANCELLATION
        );
    }
}

package com.campus.contest.recommendation.stream;

import com.campus.contest.recommendation.stream.config.RedisConnectionSettings;
import com.campus.contest.recommendation.stream.config.StreamSettings;

import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.graph.StreamNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证流处理作业的算子编排顺序、Kafka 位点策略和 Checkpoint 配置。 */
class RecommendationStreamJobTest {

    /** 数据流必须包含 Kafka Source、Redis 去重、5 分钟窗口、迟到事件侧输出和末端 Sink。 */
    @Test
    void buildsKafkaDeduplicationWindowAndRedisPipeline() {
        StreamExecutionEnvironment environment =
                StreamExecutionEnvironment.getExecutionEnvironment();
        StreamSettings settings = new StreamSettings(
                "localhost:9092",
                "contest-behavior",
                "recommendation-stream-test",
                new RedisConnectionSettings("localhost", 6379, null, 0),
                5,
                1,
                7,
                30000L,
                1
        );

        RecommendationStreamJob.buildPipeline(environment, settings);

        List<String> names = environment.getStreamGraph()
                .getStreamNodes()
                .stream()
                .map(StreamNode::getOperatorName)
                .collect(Collectors.toList());

        assertThat(names).contains(
                "Source: kafka-contest-behavior",
                "redis-event-deduplication",
                "five-minute-preference-window",
                "Sink: late-event-log",
                "Sink: discard-window-result"
        );
    }

    /** 必须关闭自动提交、只在 Checkpoint 后提交位点，并保留 AT_LEAST_ONCE 语义。 */
    @Test
    void configuresCheckpointBoundOffsetCommitAndAtLeastOnceCheckpointPolicy() {
        StreamExecutionEnvironment environment =
                StreamExecutionEnvironment.getExecutionEnvironment();
        StreamSettings settings = new StreamSettings(
                "localhost:9092",
                "contest-behavior",
                "recommendation-stream-test",
                new RedisConnectionSettings("localhost", 6379, null, 0),
                5,
                1,
                7,
                30000L,
                1
        );

        RecommendationStreamJob.configureEnvironment(environment, settings);

        CheckpointConfig checkpointConfig = environment.getCheckpointConfig();
        assertThat(checkpointConfig.getCheckpointInterval()).isEqualTo(30000L);
        assertThat(checkpointConfig.getCheckpointingMode())
                .isEqualTo(CheckpointingMode.AT_LEAST_ONCE);
        assertThat(checkpointConfig.getMinPauseBetweenCheckpoints()).isEqualTo(5000L);
        assertThat(checkpointConfig.getCheckpointTimeout()).isEqualTo(60000L);
        assertThat(checkpointConfig.getMaxConcurrentCheckpoints()).isEqualTo(1);
        assertThat(checkpointConfig.getExternalizedCheckpointCleanup())
                .isEqualTo(
                        CheckpointConfig.ExternalizedCheckpointCleanup.RETAIN_ON_CANCELLATION
                );

        Properties properties = RecommendationStreamJob.kafkaSourceProperties();
        assertThat(properties.getProperty("enable.auto.commit")).isEqualTo("false");
        assertThat(properties.getProperty("commit.offsets.on.checkpoint")).isEqualTo("true");
        assertThat(properties.getProperty("partition.discovery.interval.ms")).isEqualTo("30000");
    }
}

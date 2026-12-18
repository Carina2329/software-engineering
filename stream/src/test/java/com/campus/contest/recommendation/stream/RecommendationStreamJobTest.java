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

class RecommendationStreamJobTest {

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

package com.campus.contest.recommendation.stream.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 验证 Flink 配置的优先级、冻结默认值和非法启动参数会在提交作业前失败。 */
class StreamSettingsTest {

    /** 命令行应覆盖环境变量，未覆盖项继续使用环境变量或代码默认值。 */
    @Test
    void commandLineOverridesEnvironmentAndDefaultsAreStable() {
        StreamSettings settings = StreamSettings.fromArgs(
                new String[]{
                        "--kafka-bootstrap-servers", "kafka:29092",
                        "--redis-port=6380"
                },
                Map.of(
                        "KAFKA_BOOTSTRAP_SERVERS", "environment-broker:9092",
                        "REDIS_HOST", "redis",
                        "RECOMMENDATION_KAFKA_TOPIC", "contract-topic"
                )
        );

        assertThat(settings.getKafkaBootstrapServers()).isEqualTo("kafka:29092");
        assertThat(settings.getKafkaTopic()).isEqualTo("contract-topic");
        assertThat(settings.getKafkaGroupId()).isEqualTo("recommendation-stream");
        assertThat(settings.getRedis().getHost()).isEqualTo("redis");
        assertThat(settings.getRedis().getPort()).isEqualTo(6380);
        assertThat(settings.getWindowMinutes()).isEqualTo(5);
        assertThat(settings.getWatermarkMinutes()).isEqualTo(1);
        assertThat(settings.getRetentionDays()).isEqualTo(7);
        assertThat(settings.getCheckpointIntervalMs()).isEqualTo(30000L);
        assertThat(settings.getParallelism()).isEqualTo(1);
    }

    /** 窗口长度必须为正数，0 或负数必须拒绝。 */
    @Test
    void rejectsNonPositiveWindow() {
        assertThatThrownBy(() -> StreamSettings.fromArgs(
                new String[]{"--window-minutes=0"},
                Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window minutes");
    }

    /** 不支持的位置参数必须显式失败，不能静默忽略错误配置。 */
    @Test
    void rejectsUnknownArguments() {
        assertThatThrownBy(() -> StreamSettings.fromArgs(
                new String[]{"positional-value"},
                Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported argument");
    }
}

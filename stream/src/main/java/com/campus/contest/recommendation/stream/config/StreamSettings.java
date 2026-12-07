package com.campus.contest.recommendation.stream.config;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * 实时推荐 Flink 作业的完整运行配置。
 *
 * <p>配置优先级为命令行参数 → 环境变量 → 代码默认值。命令行参数格式支持
 * {@code --key=value} 和 {@code --key value}，便于 Docker 启动和本地联调分别
 * 覆盖 Kafka、Redis、窗口、水位线及 checkpoint 参数。</p>
 */
public final class StreamSettings implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String kafkaBootstrapServers;
    private final String kafkaTopic;
    private final String kafkaGroupId;
    private final RedisConnectionSettings redis;
    private final int windowMinutes;
    private final int watermarkMinutes;
    private final int retentionDays;
    private final long checkpointIntervalMs;
    private final int parallelism;

    /** 创建并校验一次作业运行配置，所有窗口和并行度必须为正数。 */
    public StreamSettings(
            String kafkaBootstrapServers,
            String kafkaTopic,
            String kafkaGroupId,
            RedisConnectionSettings redis,
            int windowMinutes,
            int watermarkMinutes,
            int retentionDays,
            long checkpointIntervalMs,
            int parallelism
    ) {
        this.kafkaBootstrapServers = requireText(
                kafkaBootstrapServers,
                "kafka bootstrap servers"
        );
        this.kafkaTopic = requireText(kafkaTopic, "kafka topic");
        this.kafkaGroupId = requireText(kafkaGroupId, "kafka group id");
        this.redis = redis;
        this.windowMinutes = requirePositive(windowMinutes, "window minutes");
        this.watermarkMinutes = requirePositive(watermarkMinutes, "watermark minutes");
        this.retentionDays = requirePositive(retentionDays, "retention days");
        if (checkpointIntervalMs <= 0) {
            throw new IllegalArgumentException("checkpoint interval must be > 0");
        }
        this.checkpointIntervalMs = checkpointIntervalMs;
        this.parallelism = requirePositive(parallelism, "parallelism");
    }

    /** 生产入口：从当前进程命令行和环境变量读取配置。 */
    public static StreamSettings fromSystemEnvironment(String[] args) {
        return fromArgs(args, System.getenv());
    }

    /**
     * 可测试的配置解析入口。
     *
     * <p>先把 Kafka 和 Redis 连接参数拆出，再读取 5 分钟窗口、1 分钟水位线、
     * 7 天特征保留期、checkpoint 间隔和并行度。默认值对应已经冻结的第一版口径。</p>
     */
    static StreamSettings fromArgs(String[] args, Map<String, String> environment) {
        Map<String, String> cli = parseArguments(args);
        Map<String, String> env = environment == null ? Map.of() : environment;

        String redisHost = value(cli, env, "redis-host", "REDIS_HOST", "localhost");
        int redisPort = parseInt(
                value(cli, env, "redis-port", "REDIS_PORT", "6379"),
                "redis port"
        );
        String redisPassword = value(
                cli,
                env,
                "redis-password",
                "REDIS_PASSWORD",
                ""
        );
        int redisDatabase = parseInt(
                value(cli, env, "redis-database", "REDIS_DATABASE", "0"),
                "redis database"
        );

        return new StreamSettings(
                value(
                        cli,
                        env,
                        "kafka-bootstrap-servers",
                        "KAFKA_BOOTSTRAP_SERVERS",
                        "localhost:9092"
                ),
                value(
                        cli,
                        env,
                        "kafka-topic",
                        "RECOMMENDATION_KAFKA_TOPIC",
                        "contest-behavior"
                ),
                value(
                        cli,
                        env,
                        "kafka-group-id",
                        "RECOMMENDATION_KAFKA_GROUP_ID",
                        "recommendation-stream"
                ),
                new RedisConnectionSettings(redisHost, redisPort, redisPassword, redisDatabase),
                parseInt(
                        value(
                                cli,
                                env,
                                "window-minutes",
                                "RECOMMENDATION_WINDOW_MINUTES",
                                "5"
                        ),
                        "window minutes"
                ),
                parseInt(
                        value(
                                cli,
                                env,
                                "watermark-minutes",
                                "RECOMMENDATION_WATERMARK_MINUTES",
                                "1"
                        ),
                        "watermark minutes"
                ),
                parseInt(
                        value(
                                cli,
                                env,
                                "retention-days",
                                "RECOMMENDATION_RETENTION_DAYS",
                                "7"
                        ),
                        "retention days"
                ),
                parseLong(
                        value(
                                cli,
                                env,
                                "checkpoint-interval-ms",
                                "RECOMMENDATION_CHECKPOINT_INTERVAL_MS",
                                "30000"
                        ),
                        "checkpoint interval"
                ),
                parseInt(
                        value(
                                cli,
                                env,
                                "parallelism",
                                "RECOMMENDATION_PARALLELISM",
                                "1"
                        ),
                        "parallelism"
                )
        );
    }

    /** 将 Flink 的 {@code --key=value} 参数解析成便于优先查找的 Map。 */
    private static Map<String, String> parseArguments(String[] args) {
        Map<String, String> result = new HashMap<>();
        if (args == null) {
            return result;
        }
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if (argument == null || !argument.startsWith("--")) {
                throw new IllegalArgumentException("unsupported argument: " + argument);
            }
            String body = argument.substring(2);
            int separator = body.indexOf('=');
            if (separator >= 0) {
                result.put(body.substring(0, separator), body.substring(separator + 1));
                continue;
            }
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("missing value for argument: " + argument);
            }
            result.put(body, args[++index]);
        }
        return result;
    }

    /** 按命令行、环境变量、默认值的顺序读取一个配置项。 */
    private static String value(
            Map<String, String> cli,
            Map<String, String> environment,
            String cliKey,
            String environmentKey,
            String defaultValue
    ) {
        String cliValue = cli.get(cliKey);
        if (cliValue != null) {
            return cliValue;
        }
        String environmentValue = environment.get(environmentKey);
        return environmentValue == null ? defaultValue : environmentValue;
    }

    private static int parseInt(String value, String name) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    private static long parseLong(String value, String name) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a long integer", exception);
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be > 0");
        }
        return value;
    }

    public String getKafkaBootstrapServers() {
        return kafkaBootstrapServers;
    }

    public String getKafkaTopic() {
        return kafkaTopic;
    }

    public String getKafkaGroupId() {
        return kafkaGroupId;
    }

    public RedisConnectionSettings getRedis() {
        return redis;
    }

    public int getWindowMinutes() {
        return windowMinutes;
    }

    public int getWatermarkMinutes() {
        return watermarkMinutes;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public long getCheckpointIntervalMs() {
        return checkpointIntervalMs;
    }

    public int getParallelism() {
        return parallelism;
    }
}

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

    /** Flink 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** Kafka broker 地址列表，例如 kafka:9092。 */
    private final String kafkaBootstrapServers;
    /** 行为事件 Topic 名称。 */
    private final String kafkaTopic;
    /** Flink Kafka 消费组，决定 group offset 归属。 */
    private final String kafkaGroupId;
    /** Redis 连接配置。 */
    private final RedisConnectionSettings redis;
    /** 滚动窗口长度（分钟），默认 5。 */
    private final int windowMinutes;
    /** 允许迟到多久的水位线（分钟），默认 1。 */
    private final int watermarkMinutes;
    /** Redis 偏好特征保留天数，默认 7。 */
    private final int retentionDays;
    /** Checkpoint 周期（毫秒），默认 30000。 */
    private final long checkpointIntervalMs;
    /** Flink 作业并行度。 */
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

    /** 校验并解析整数配置值；非法内容直接让作业启动失败，避免带错误配置运行。 */
    private static int parseInt(String value, String name) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    /** 校验并解析长整数配置值。 */
    private static long parseLong(String value, String name) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a long integer", exception);
        }
    }

    /** 校验配置文本不能为空，并去除首尾空白。 */
    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    /** 校验窗口、水位线、保留期和并行度必须大于 0。 */
    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be > 0");
        }
        return value;
    }

    /** 返回 Kafka bootstrap servers。 */
    public String getKafkaBootstrapServers() {
        return kafkaBootstrapServers;
    }

    /** 返回消费 Topic。 */
    public String getKafkaTopic() {
        return kafkaTopic;
    }

    /** 返回 Kafka 消费组。 */
    public String getKafkaGroupId() {
        return kafkaGroupId;
    }

    /** 返回 Redis 连接配置对象。 */
    public RedisConnectionSettings getRedis() {
        return redis;
    }

    /** 返回窗口分钟数。 */
    public int getWindowMinutes() {
        return windowMinutes;
    }

    /** 返回水位线容忍分钟数。 */
    public int getWatermarkMinutes() {
        return watermarkMinutes;
    }

    /** 返回 Redis 特征保留天数。 */
    public int getRetentionDays() {
        return retentionDays;
    }

    /** 返回 Checkpoint 间隔毫秒数。 */
    public long getCheckpointIntervalMs() {
        return checkpointIntervalMs;
    }

    /** 返回 Flink 并行度。 */
    public int getParallelism() {
        return parallelism;
    }
}

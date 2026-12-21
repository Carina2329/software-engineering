package com.campus.contest.searchsync.config;

import java.nio.file.Path;
import java.time.Duration;

/**
 * search-sync 连接 Canal 的参数。
 *
 * <p>destination 表示 Canal Server 上的一组 instance；filterRegex 决定只监听
 * 哪些库表。checkpointFile 是 search-sync 自己的业务状态文件，不等同于 Canal
 * Server 内部的 ACK 元数据。</p>
 *
 * @param host           Canal Server 主机
 * @param port           Canal Server TCP 端口，默认 11111
 * @param destination    Canal instance/destination 名称；一个 destination 只能独占消费
 * @param username       Canal 用户名，可为空
 * @param password       Canal 密码，可为空；日志中禁止打印
 * @param filterRegex    订阅哪些库表的 Java 正则
 * @param batchSize      单次 getWithoutAck 最多拉取多少条 Entry
 * @param idleTimeout    一次拉取等待多久，避免没有变更时忙等
 * @param maxRetries     单条事件失败后的最大重试次数
 * @param retryBackoff   首次重试的等待时间，后续按指数增长
 * @param checkpointFile 本地业务 checkpoint 文件路径
 * @param idleExitCount  连续空轮询达到多少次后退出；0 表示常驻不退出
 */
public record CanalSettings(
        String host,
        int port,
        String destination,
        String username,
        String password,
        String filterRegex,
        int batchSize,
        Duration idleTimeout,
        int maxRetries,
        Duration retryBackoff,
        Path checkpointFile,
        int idleExitCount
) {

    public CanalSettings {
        // canonical constructor 中一次性校验所有连接参数，非法配置在启动阶段失败，
        // 避免运行到一半才发现端口、正则或重试参数错误。
        host = requireText(host, "SEARCH_CANAL_HOST");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("SEARCH_CANAL_PORT must be between 1 and 65535");
        }
        destination = requireText(destination, "SEARCH_CANAL_DESTINATION");
        if (!destination.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "SEARCH_CANAL_DESTINATION contains unsupported characters"
            );
        }
        // 用户名空值统一为 null；密码为空字符串，传给 Canal Client 时不会因为 null 出问题。
        username = blankToNull(username);
        password = password == null ? "" : password;
        filterRegex = requireText(filterRegex, "SEARCH_CANAL_FILTER_REGEX");
        if (batchSize < 1 || batchSize > 10_000) {
            throw new IllegalArgumentException("SEARCH_CANAL_BATCH_SIZE must be between 1 and 10000");
        }
        if (idleTimeout == null || idleTimeout.isZero() || idleTimeout.isNegative()) {
            throw new IllegalArgumentException("SEARCH_CANAL_IDLE_TIMEOUT must be positive");
        }
        if (maxRetries < 1 || maxRetries > 20) {
            throw new IllegalArgumentException("SEARCH_CANAL_MAX_RETRIES must be between 1 and 20");
        }
        if (retryBackoff == null || retryBackoff.isZero() || retryBackoff.isNegative()) {
            throw new IllegalArgumentException("SEARCH_CANAL_RETRY_BACKOFF must be positive");
        }
        if (checkpointFile == null) {
            throw new IllegalArgumentException("SEARCH_CANAL_CHECKPOINT_FILE must not be null");
        }
        if (idleExitCount < 0 || idleExitCount > 1000) {
            throw new IllegalArgumentException(
                    "SEARCH_CANAL_IDLE_EXIT_COUNT must be between 0 and 1000"
            );
        }
    }

    /**
     * 本地开发默认值；生产环境应通过环境变量覆盖。
     *
     * <p>默认只监听竞赛主档、届次和分类字典四类表；checkpoint 默认写到当前目录，
     * 每个并行环境应使用不同 destination 和 checkpoint 文件。</p>
     */
    public static CanalSettings defaults() {
        return new CanalSettings(
                "127.0.0.1",
                11111,
                "example",
                null,
                "",
                "contest_db\\.(contest|contest_edition|sys_dict_type|sys_dict_item)",
                100,
                Duration.ofSeconds(1),
                3,
                Duration.ofSeconds(1),
                Path.of("search-sync-state.json"),
                0
        );
    }

    /** 校验必填文本：不能为空，返回 trim 后的值；错误信息带环境变量名便于定位。 */
    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    /** 可选项为空时归一化为 null，避免空字符串参与连接参数。 */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

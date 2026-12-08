package com.campus.contest.searchsync.config;

import java.nio.file.Path;
import java.time.Duration;

/**
 * search-sync 连接 Canal 的参数。
 *
 * <p>destination 表示 Canal Server 上的一组 instance；filterRegex 决定只监听
 * 哪些库表。checkpointFile 是 search-sync 自己的业务状态文件，不等同于 Canal
 * Server 内部的 ACK 元数据。</p>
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
        // canonical constructor 中一次性校验所有连接参数，非法配置在启动阶段失败。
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

    /** 本地开发默认值；生产环境应通过环境变量覆盖。 */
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

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

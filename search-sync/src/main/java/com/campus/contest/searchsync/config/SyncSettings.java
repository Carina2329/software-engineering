package com.campus.contest.searchsync.config;

import java.time.Duration;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * search-sync 的完整运行配置。
 *
 * <p>配置由环境变量和命令行参数组成。这里集中做“必填、范围、格式”校验，
 * 后面的同步代码可以假定拿到的 URL、alias、batch size、checkpoint 路径都合法。</p>
 */
public final class SyncSettings {

    /** MySQL JDBC 连接串，例如 jdbc:mysql://127.0.0.1:3306/contest_db?...。 */
    private final String mysqlUrl;
    /** MySQL 用户名；密码只允许来自环境变量，不能写进代码或日志。 */
    private final String mysqlUsername;
    private final String mysqlPassword;
    /** Elasticsearch 节点地址列表，支持逗号分隔多个 URI；实际请求按顺序尝试。 */
    private final List<String> elasticsearchUris;
    /** ES 基础认证可选；未配置用户名时发送匿名请求。 */
    private final String elasticsearchUsername;
    private final String elasticsearchPassword;
    /** 业务查询和同步统一读取/切换的稳定别名，默认 contest_search_live。 */
    private final String alias;
    /** 建立 ES TCP 连接与单次 HTTP 请求的超时时间。 */
    private final Duration connectTimeout;
    private final Duration requestTimeout;
    /** 全量 bulk 每批文档数，必须在 1～5000 之间。 */
    private final int batchSize;
    /** 全量切换别名后是否保留旧物理索引；测试或排障时可设为 true。 */
    private final boolean keepOldIndices;
    /** 同步运行模式：bootstrap / incremental / bootstrap-then-incremental。 */
    private final SyncMode mode;
    /** Canal 连接、订阅、重试和 checkpoint 配置。 */
    private final CanalSettings canal;

    public SyncSettings(
            String mysqlUrl,
            String mysqlUsername,
            String mysqlPassword,
            List<String> elasticsearchUris,
            String elasticsearchUsername,
            String elasticsearchPassword,
            String alias,
            Duration connectTimeout,
            Duration requestTimeout,
            int batchSize,
            boolean keepOldIndices
    ) {
        this(
                mysqlUrl,
                mysqlUsername,
                mysqlPassword,
                elasticsearchUris,
                elasticsearchUsername,
                elasticsearchPassword,
                alias,
                connectTimeout,
                requestTimeout,
                batchSize,
                keepOldIndices,
                SyncMode.BOOTSTRAP,
                CanalSettings.defaults()
        );
    }

    public SyncSettings(
            String mysqlUrl,
            String mysqlUsername,
            String mysqlPassword,
            List<String> elasticsearchUris,
            String elasticsearchUsername,
            String elasticsearchPassword,
            String alias,
            Duration connectTimeout,
            Duration requestTimeout,
            int batchSize,
            boolean keepOldIndices,
            SyncMode mode,
            CanalSettings canal
    ) {
        this.mysqlUrl = requireText(mysqlUrl, "MYSQL_URL");
        this.mysqlUsername = requireText(mysqlUsername, "MYSQL_USERNAME");
        this.mysqlPassword = requireText(mysqlPassword, "MYSQL_PASSWORD");
        if (elasticsearchUris == null || elasticsearchUris.isEmpty()) {
            throw new IllegalArgumentException("SEARCH_ELASTICSEARCH_URIS must not be empty");
        }
        this.elasticsearchUris = elasticsearchUris.stream()
                .map(uri -> requireText(uri, "SEARCH_ELASTICSEARCH_URIS"))
                .map(uri -> uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri)
                .distinct()
                .toList();
        this.elasticsearchUsername = blankToNull(elasticsearchUsername);
        this.elasticsearchPassword = blankToNull(elasticsearchPassword);
        this.alias = requireText(alias, "SEARCH_CONTEST_ALIAS");
        if (!alias.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("SEARCH_CONTEST_ALIAS contains unsupported characters");
        }
        this.connectTimeout = requirePositive(connectTimeout, "SEARCH_ES_CONNECT_TIMEOUT");
        this.requestTimeout = requirePositive(requestTimeout, "SEARCH_ES_SOCKET_TIMEOUT");
        if (batchSize < 1 || batchSize > 5000) {
            throw new IllegalArgumentException("batch size must be between 1 and 5000");
        }
        this.batchSize = batchSize;
        this.keepOldIndices = keepOldIndices;
        this.mode = mode == null ? SyncMode.BOOTSTRAP : mode;
        if (canal == null) {
            throw new IllegalArgumentException("Canal settings must not be null");
        }
        this.canal = canal;
    }

    /**
     * 从进程环境变量和 CLI 参数创建配置。
     *
     * <p>密码只从环境读取，不接受源码常量，避免凭据进入 Git。</p>
     */
    public static SyncSettings fromEnvironment(String[] args) {
        return from(args, System.getenv());
    }

    /**
     * 可测试版本：环境变量以 Map 传入，不依赖真实进程环境。
     *
     * <p>缺省值只表示开发环境默认，生产部署仍应显式提供连接信息和密钥。</p>
     */
    static SyncSettings from(String[] args, Map<String, String> environment) {
        Map<String, String> cli = parseArguments(args);
        int batchSize;
        try {
            batchSize = Integer.parseInt(cli.getOrDefault("batch-size", "500"));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("batch-size must be an integer", exception);
        }
        boolean keepOldIndices = Boolean.parseBoolean(
                cli.getOrDefault("keep-old-indices", "false")
        );
        SyncMode mode = SyncMode.parse(cli.get("mode"));
        String uris = environment.get("SEARCH_ELASTICSEARCH_URIS");
        return new SyncSettings(
                environment.get("MYSQL_URL"),
                environment.get("MYSQL_USERNAME"),
                environment.get("MYSQL_PASSWORD"),
                uris == null ? List.of() : Arrays.stream(uris.split(","))
                        .map(String::trim)
                        .filter(value -> !value.isBlank())
                        .toList(),
                environment.get("SEARCH_ES_USERNAME"),
                environment.get("SEARCH_ES_PASSWORD"),
                environment.getOrDefault("SEARCH_CONTEST_ALIAS", "contest_search_live"),
                parseDuration(
                        environment.getOrDefault("SEARCH_ES_CONNECT_TIMEOUT", "3s"),
                        "SEARCH_ES_CONNECT_TIMEOUT"
                ),
                parseDuration(
                        environment.getOrDefault("SEARCH_ES_SOCKET_TIMEOUT", "10s"),
                        "SEARCH_ES_SOCKET_TIMEOUT"
                ),
                batchSize,
                keepOldIndices,
                mode,
                new CanalSettings(
                        environment.getOrDefault("SEARCH_CANAL_HOST", "127.0.0.1"),
                        parseInteger(
                                environment.getOrDefault("SEARCH_CANAL_PORT", "11111"),
                                "SEARCH_CANAL_PORT"
                        ),
                        environment.getOrDefault("SEARCH_CANAL_DESTINATION", "example"),
                        environment.get("SEARCH_CANAL_USERNAME"),
                        environment.get("SEARCH_CANAL_PASSWORD"),
                        environment.getOrDefault(
                                "SEARCH_CANAL_FILTER_REGEX",
                                "contest_db\\.(contest|contest_edition|sys_dict_type|sys_dict_item)"
                        ),
                        parseInteger(
                                environment.getOrDefault("SEARCH_CANAL_BATCH_SIZE", "100"),
                                "SEARCH_CANAL_BATCH_SIZE"
                        ),
                        parseDuration(
                                environment.getOrDefault("SEARCH_CANAL_IDLE_TIMEOUT", "1s"),
                                "SEARCH_CANAL_IDLE_TIMEOUT"
                        ),
                        parseInteger(
                                environment.getOrDefault("SEARCH_CANAL_MAX_RETRIES", "3"),
                                "SEARCH_CANAL_MAX_RETRIES"
                        ),
                        parseDuration(
                                environment.getOrDefault("SEARCH_CANAL_RETRY_BACKOFF", "1s"),
                                "SEARCH_CANAL_RETRY_BACKOFF"
                        ),
                        Path.of(environment.getOrDefault(
                                "SEARCH_CANAL_CHECKPOINT_FILE",
                                "search-sync-state.json"
                        )),
                        parseInteger(
                                environment.getOrDefault("SEARCH_CANAL_IDLE_EXIT_COUNT", "0"),
                                "SEARCH_CANAL_IDLE_EXIT_COUNT"
                        )
                )
        );
    }

    /** 支持 --name=value 和 --name value 两种 CLI 写法。 */
    private static Map<String, String> parseArguments(String[] args) {
        if (args == null) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>();
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if ("--help".equals(argument)) {
                throw new HelpRequestedException();
            }
            if (!argument.startsWith("--")) {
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

    /** 解析带 ms/s 后缀的时长；无后缀时按秒处理。 */
    private static Duration parseDuration(String value, String name) {
        String normalized = value == null ? "" : value.trim().toLowerCase();
        try {
            if (normalized.endsWith("ms")) {
                return Duration.ofMillis(Long.parseLong(
                        normalized.substring(0, normalized.length() - 2)
                ));
            }
            if (normalized.endsWith("s")) {
                return Duration.ofSeconds(Long.parseLong(
                        normalized.substring(0, normalized.length() - 1)
                ));
            }
            return Duration.ofSeconds(Long.parseLong(normalized));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must use ms or s duration", exception);
        }
    }

    /** 解析整数，并在错误信息中包含变量名，便于启动时定位配置。 */
    private static int parseInteger(String value, String name) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    /** 必填文本去空白后不能为空。 */
    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    /** 可选用户名/密码为空时统一成 null。 */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** 超时必须大于 0，防止客户端立即失败。 */
    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    /** 返回 MySQL JDBC URL；仅在建立读取连接时使用。 */
    public String getMysqlUrl() {
        return mysqlUrl;
    }

    /** 返回 MySQL 用户名。 */
    public String getMysqlUsername() {
        return mysqlUsername;
    }

    /** 返回 MySQL 密码；调用方不得把它写进日志或异常信息。 */
    public String getMysqlPassword() {
        return mysqlPassword;
    }

    /** 返回规范化后的 ES 节点列表；末尾斜杠已在构造时去掉。 */
    public List<String> getElasticsearchUris() {
        return elasticsearchUris;
    }

    /** 返回 ES 基础认证用户名，未配置时为 null。 */
    public String getElasticsearchUsername() {
        return elasticsearchUsername;
    }

    /** 返回 ES 基础认证密码，未配置时为 null。 */
    public String getElasticsearchPassword() {
        return elasticsearchPassword;
    }

    /** 返回业务查询使用的稳定别名。 */
    public String getAlias() {
        return alias;
    }

    /** 返回 ES 建连超时时间。 */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    /** 返回 ES 单次请求超时时间。 */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /** 返回全量 bulk 每批大小。 */
    public int getBatchSize() {
        return batchSize;
    }

    /** 返回切换别名后是否保留旧物理索引。 */
    public boolean isKeepOldIndices() {
        return keepOldIndices;
    }

    /** 返回当前同步运行模式。 */
    public SyncMode getMode() {
        return mode;
    }

    /** 返回 Canal 相关配置。 */
    public CanalSettings getCanal() {
        return canal;
    }

    /** 用户传入 --help 时抛出的内部控制异常，用于打印用法后正常退出。 */
    public static final class HelpRequestedException extends RuntimeException {
    }
}

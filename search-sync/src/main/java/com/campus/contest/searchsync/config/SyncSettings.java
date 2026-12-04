package com.campus.contest.searchsync.config;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SyncSettings {

    private final String mysqlUrl;
    private final String mysqlUsername;
    private final String mysqlPassword;
    private final List<String> elasticsearchUris;
    private final String elasticsearchUsername;
    private final String elasticsearchPassword;
    private final String alias;
    private final Duration connectTimeout;
    private final Duration requestTimeout;
    private final int batchSize;
    private final boolean keepOldIndices;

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
    }

    public static SyncSettings fromEnvironment(String[] args) {
        return from(args, System.getenv());
    }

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
                keepOldIndices
        );
    }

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

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    public String getMysqlUrl() {
        return mysqlUrl;
    }

    public String getMysqlUsername() {
        return mysqlUsername;
    }

    public String getMysqlPassword() {
        return mysqlPassword;
    }

    public List<String> getElasticsearchUris() {
        return elasticsearchUris;
    }

    public String getElasticsearchUsername() {
        return elasticsearchUsername;
    }

    public String getElasticsearchPassword() {
        return elasticsearchPassword;
    }

    public String getAlias() {
        return alias;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public boolean isKeepOldIndices() {
        return keepOldIndices;
    }

    public static final class HelpRequestedException extends RuntimeException {
    }
}

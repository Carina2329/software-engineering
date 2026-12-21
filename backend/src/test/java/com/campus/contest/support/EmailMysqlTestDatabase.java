package com.campus.contest.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 邮箱字段加密集成测试使用的隔离 MySQL 临时库。
 *
 * <p>只允许创建和删除名称以 contest_email_field_test_ 开头的随机测试库，
 * 不连接或修改 contest_db。</p>
 */
public final class EmailMysqlTestDatabase implements AutoCloseable {

    private static final String DATABASE_PREFIX = "contest_email_field_test_";
    private static final String DEFAULT_SERVER_URL =
            "jdbc:mysql://127.0.0.1:3306/?useUnicode=true&characterEncoding=utf8"
                    + "&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false";

    private static final String SERVER_URL = System.getenv().getOrDefault(
            "EMAIL_FIELD_TEST_MYSQL_URL",
            DEFAULT_SERVER_URL
    );
    private static final String USER = System.getenv().getOrDefault(
            "EMAIL_FIELD_TEST_MYSQL_USER",
            "root"
    );
    private static final String PASSWORD = System.getenv().getOrDefault(
            "EMAIL_FIELD_TEST_MYSQL_PASSWORD",
            "root123"
    );

    private final String databaseName;
    private final String jdbcUrl;
    private boolean closed;

    private EmailMysqlTestDatabase(String databaseName, String jdbcUrl) {
        this.databaseName = databaseName;
        this.jdbcUrl = jdbcUrl;
    }

    public static EmailMysqlTestDatabase create() throws SQLException {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String databaseName = DATABASE_PREFIX + suffix;
        assertSafeDatabaseName(databaseName);
        try (Connection connection = openServerConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(
                    "CREATE DATABASE `" + databaseName + "` "
                            + "CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
            );
        }
        return new EmailMysqlTestDatabase(databaseName, withDatabase(SERVER_URL, databaseName));
    }

    public String databaseName() {
        return databaseName;
    }

    public String jdbcUrl() {
        return jdbcUrl;
    }

    public String user() {
        return USER;
    }

    public String password() {
        return PASSWORD;
    }

    public Connection openConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, USER, PASSWORD);
    }

    public static String randomSuffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    public static void executeSqlScript(Connection connection, Path scriptPath)
            throws IOException, SQLException {
        List<String> statements = splitStatements(Files.readString(scriptPath, StandardCharsets.UTF_8));
        try (Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                if (statement.execute(sql)) {
                    try (ResultSet ignored = statement.getResultSet()) {
                        while (ignored.next()) {
                            // 只读取结果，避免驱动保留未关闭的结果集。
                        }
                    }
                }
            }
        }
    }

    static List<String> splitStatements(String script) {
        List<String> statements = new ArrayList<>();
        String delimiter = ";";
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\\R", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            if (trimmed.regionMatches(true, 0, "DELIMITER ", 0, "DELIMITER ".length())) {
                delimiter = trimmed.substring("DELIMITER ".length()).trim();
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(delimiter)) {
                String sql = current.toString().trim();
                sql = sql.substring(0, sql.length() - delimiter.length()).trim();
                if (!sql.isEmpty()) {
                    statements.add(sql);
                }
                current.setLength(0);
            }
        }
        String remaining = current.toString().trim();
        if (!remaining.isEmpty()) {
            statements.add(remaining);
        }
        return statements;
    }

    @Override
    public void close() throws SQLException {
        if (closed) {
            return;
        }
        closed = true;
        assertSafeDatabaseName(databaseName);
        try (Connection connection = openServerConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + databaseName + "`");
        }
    }

    private static Connection openServerConnection() throws SQLException {
        return DriverManager.getConnection(SERVER_URL, USER, PASSWORD);
    }

    private static String withDatabase(String serverUrl, String databaseName) {
        int queryIndex = serverUrl.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? serverUrl.substring(0, queryIndex) : serverUrl;
        String query = queryIndex >= 0 ? serverUrl.substring(queryIndex) : "";
        int schemeIndex = withoutQuery.indexOf("://");
        int pathIndex = withoutQuery.indexOf('/', schemeIndex + 3);
        String authority = pathIndex >= 0 ? withoutQuery.substring(0, pathIndex) : withoutQuery;
        return authority + "/" + databaseName + query;
    }

    private static void assertSafeDatabaseName(String databaseName) {
        if (databaseName == null
                || !databaseName.matches(DATABASE_PREFIX + "[0-9a-f]{12}")) {
            throw new IllegalStateException("拒绝操作非邮箱字段测试库: " + databaseName);
        }
    }
}
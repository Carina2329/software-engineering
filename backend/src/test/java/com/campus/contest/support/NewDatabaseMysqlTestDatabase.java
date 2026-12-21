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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 按 README 新库初始化顺序创建隔离 MySQL 空库，供迁移与发布集成测试使用。
 *
 * <p>只创建、删除以 contest_new_db_init_test_ 开头的随机测试库，不会连接或修改 contest_db。</p>
 */
public final class NewDatabaseMysqlTestDatabase implements AutoCloseable {

    private static final String DATABASE_PREFIX = "contest_new_db_init_test_";
    private static final String DEFAULT_SERVER_URL =
            "jdbc:mysql://127.0.0.1:3306/?useUnicode=true&characterEncoding=utf8"
                    + "&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false";
    private static final String SERVER_URL = environment(
            "NEW_DATABASE_TEST_MYSQL_URL", DEFAULT_SERVER_URL
    );
    private static final String USER = environment(
            "NEW_DATABASE_TEST_MYSQL_USER", "root"
    );
    private static final String PASSWORD = environment(
            "NEW_DATABASE_TEST_MYSQL_PASSWORD", "root123"
    );
    private static final Path REPOSITORY_ROOT = locateRepositoryRoot();
    private static final Path SQL_ROOT = REPOSITORY_ROOT.resolve("docs/sql");
    private static final Pattern README_SQL_COMMAND = Pattern.compile(
            "mysql\\s+.*<\\s+.*?docs/sql/([A-Za-z0-9._-]+\\.sql)\\s*$"
    );

    private final String databaseName;
    private final String jdbcUrl;
    private boolean closed;

    private NewDatabaseMysqlTestDatabase(String databaseName, String jdbcUrl) {
        this.databaseName = databaseName;
        this.jdbcUrl = jdbcUrl;
    }

    /** 新建空库并严格按 README 的全新开发库清单执行全部 SQL。 */
    public static NewDatabaseMysqlTestDatabase createAndInitialize() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String databaseName = DATABASE_PREFIX + suffix;
        assertSafeDatabaseName(databaseName);
        String jdbcUrl = withDatabase(SERVER_URL, databaseName);
        try {
            try (Connection server = openServerConnection();
                 Statement statement = server.createStatement()) {
                statement.execute(
                        "CREATE DATABASE `" + databaseName + "` "
                                + "CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
                );
            }
            try (Connection target = DriverManager.getConnection(
                    jdbcUrl, USER, PASSWORD
            )) {
                for (String file : readFreshInstallSqlFiles()) {
                    executeSqlScript(target, SQL_ROOT.resolve(file));
                }
            }
            return new NewDatabaseMysqlTestDatabase(databaseName, jdbcUrl);
        } catch (Exception exception) {
            dropDatabase(databaseName);
            throw exception;
        }
    }

    /** 从 README 启动步骤解析新库初始化清单，防止测试与用户实际执行顺序漂移。 */
    public static List<String> readFreshInstallSqlFiles() throws IOException {
        List<String> files = new ArrayList<>();
        boolean inFreshInstall = false;
        for (String line : Files.readAllLines(
                REPOSITORY_ROOT.resolve("README.md"), StandardCharsets.UTF_8
        )) {
            String trimmed = line.trim();
            if (trimmed.startsWith("# 2. 初始化全新的开发数据库")) {
                inFreshInstall = true;
                continue;
            }
            if (inFreshInstall && trimmed.startsWith("# 3. 启动后端")) {
                break;
            }
            if (!inFreshInstall) {
                continue;
            }
            Matcher matcher = README_SQL_COMMAND.matcher(line);
            if (matcher.find()) {
                files.add(matcher.group(1));
            }
        }
        return files;
    }

    public static Path sqlRoot() {
        return SQL_ROOT;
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

    private static void executeSqlScript(Connection connection, Path script)
            throws IOException, SQLException {
        String delimiter = ";";
        StringBuilder pending = new StringBuilder();
        for (String line : Files.readAllLines(script, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "DELIMITER ", 0, "DELIMITER ".length())) {
                if (hasExecutableSql(pending)) {
                    throw new IllegalStateException(
                            "Incomplete SQL before DELIMITER in " + script
                    );
                }
                delimiter = trimmed.substring("DELIMITER ".length()).trim();
                continue;
            }
            pending.append(line).append('\n');
            String sql = pending.toString().stripTrailing();
            if (!sql.endsWith(delimiter)) {
                continue;
            }
            sql = sql.substring(0, sql.length() - delimiter.length()).strip();
            if (!sql.isBlank()) {
                executeStatement(connection, sql);
            }
            pending.setLength(0);
        }
        if (hasExecutableSql(pending)) {
            throw new IllegalStateException("Incomplete SQL at end of " + script);
        }
    }

    private static void executeStatement(Connection connection, String sql)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            boolean hasResult = statement.execute(sql);
            while (true) {
                if (hasResult) {
                    try (ResultSet rows = statement.getResultSet()) {
                        while (rows.next()) {
                            // 消费存储过程调用产生的查询结果，避免残留结果集阻塞后续脚本。
                        }
                    }
                } else if (statement.getUpdateCount() == -1) {
                    break;
                }
                hasResult = statement.getMoreResults();
            }
        }
    }

    private static boolean hasExecutableSql(StringBuilder pending) {
        return pending.toString().lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .anyMatch(line -> !line.startsWith("--"));
    }

    private static Connection openServerConnection() throws SQLException {
        return DriverManager.getConnection(SERVER_URL, USER, PASSWORD);
    }

    private static void dropDatabase(String databaseName) throws SQLException {
        assertSafeDatabaseName(databaseName);
        try (Connection server = openServerConnection();
             Statement statement = server.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + databaseName + "`");
        }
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

    private static Path locateRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("README.md"))
                    && Files.isDirectory(current.resolve("docs/sql"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法从当前目录定位仓库根目录");
    }

    private static void assertSafeDatabaseName(String databaseName) {
        if (databaseName == null
                || !databaseName.matches(DATABASE_PREFIX + "[0-9a-f]{12}")) {
            throw new IllegalStateException("拒绝操作非新库初始化测试数据库: " + databaseName);
        }
    }

    private static String environment(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    @Override
    public void close() throws SQLException {
        if (closed) {
            return;
        }
        closed = true;
        dropDatabase(databaseName);
    }
}
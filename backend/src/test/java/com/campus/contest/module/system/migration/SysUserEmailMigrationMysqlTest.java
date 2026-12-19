package com.campus.contest.module.system.migration;

import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import com.campus.contest.support.EmailMysqlTestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * sys_user.email 在隔离 MySQL 临时库上的迁移、校验、回滚回归。
 *
 * <p>默认不运行；需在本地或 CI 配置测试库服务器后设置 RUN_EMAIL_FIELD_MYSQL_TESTS=true。
 * 每个测试只创建、操作、删除 contest_email_field_test_* 临时库，不连接 contest_db。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_EMAIL_FIELD_MYSQL_TESTS", matches = "true")
class SysUserEmailMigrationMysqlTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Path MIGRATION_SQL = resolveMigrationSql();

    @Test
    void encryptVerifyRollbackAndCommandAreRepeatableAndLogsStayRedacted() throws Exception {
        try (EmailMysqlTestDatabase database = EmailMysqlTestDatabase.create()) {
            String encryptKey = randomKey();
            String indexKey = randomKey();
            EmailFieldCryptoService crypto = EmailFieldCryptoService.forKeys(encryptKey, indexKey);
            String suffix = EmailMysqlTestDatabase.randomSuffix();
            String emailA = "student-" + suffix + "@example.test";
            String emailB = "teacher-" + suffix + "@example.edu";
            String preEncryptedEmail = "pre-" + suffix + "@example.org";

            long userA;
            long userB;
            long userNull;
            long userPreEncrypted;
            String preEncryptedCipher;
            try (Connection connection = database.openConnection()) {
                createOldSchema(connection);
                userA = insertOldUser(connection, "student_" + suffix, emailA);
                userNull = insertOldUser(connection, "null_" + suffix, null);
                userB = insertOldUser(connection, "teacher_" + suffix, emailB);

                EmailMysqlTestDatabase.executeSqlScript(connection, MIGRATION_SQL);
                EmailMysqlTestDatabase.executeSqlScript(connection, MIGRATION_SQL);

                assertTargetSchema(connection);
                userPreEncrypted = insertEncryptedUser(connection, "pre_" + suffix, preEncryptedEmail, crypto);
                preEncryptedCipher = readRow(connection, userPreEncrypted).email();
            }

            RecordingLog logs = new RecordingLog();
            SysUserEmailMigrationService service = createService(database, crypto, 2, logs);
            Map<String, String> environment = commandEnvironment(database, encryptKey, indexKey);

            SysUserEmailMigrationService.Result encryptResult = service.encrypt();
            assertThat(encryptResult.success()).as("result=%s logs=%s", encryptResult, logs.entries()).isTrue();
            assertThat(encryptResult.processed()).isEqualTo(4);
            assertThat(encryptResult.batches()).isGreaterThanOrEqualTo(2);
            assertThat(service.encrypt().success()).as("logs=%s", logs.entries()).isTrue();

            SysUserEmailMigrationService.Result verifyResult = service.verify();
            assertThat(verifyResult.success()).isTrue();
            assertThat(verifyResult.processed()).isEqualTo(4);
            assertThat(verifyResult.failed()).isZero();

            try (Connection connection = database.openConnection()) {
                assertEncryptedRow(connection, userA, emailA, crypto);
                assertEncryptedRow(connection, userB, emailB, crypto);
                assertEncryptedRow(connection, userPreEncrypted, preEncryptedEmail, crypto);
                assertThat(readRow(connection, userPreEncrypted).email()).isEqualTo(preEncryptedCipher);
                RawUser nullRow = readRow(connection, userNull);
                assertThat(nullRow.email()).isNull();
                assertThat(nullRow.emailHash()).isNull();
            }

            assertThat(SysUserEmailMigrationCommand.run(new String[]{"verify"}, environment, logs)).isZero();
            assertThat(SysUserEmailMigrationCommand.run(new String[]{"rollback"}, environment, logs)).isZero();
            assertThat(SysUserEmailMigrationCommand.run(new String[]{"rollback"}, environment, logs)).isZero();

            try (Connection connection = database.openConnection()) {
                assertRolledBackSchema(connection);
                assertPlaintextRow(connection, userA, emailA);
                assertPlaintextRow(connection, userB, emailB);
                assertPlaintextRow(connection, userPreEncrypted, preEncryptedEmail);
                assertThat(readEmail(connection, userNull)).isNull();
            }

            assertThat(service.encrypt().success()).as("logs=%s", logs.entries()).isTrue();
            assertThat(service.verify().success()).isTrue();
            assertThat(service.rollback().success()).isTrue();
            assertThat(service.rollback().success()).isTrue();

            List<String> secrets = List.of(
                    encryptKey,
                    indexKey,
                    emailA,
                    emailB,
                    preEncryptedEmail,
                    preEncryptedCipher
            );
            assertLogsContainNoSecrets(logs, secrets);
        }
    }
    @Test
    void verifyRejectsTamperedCiphertextPlaintextHashMismatchSchemaAndWrongKey() throws Exception {
        try (EmailMysqlTestDatabase database = EmailMysqlTestDatabase.create()) {
            String encryptKey = randomKey();
            String indexKey = randomKey();
            EmailFieldCryptoService crypto = EmailFieldCryptoService.forKeys(encryptKey, indexKey);
            String suffix = EmailMysqlTestDatabase.randomSuffix();
            String email = "verify-" + suffix + "@example.test";

            long userId;
            try (Connection connection = database.openConnection()) {
                createOldSchema(connection);
                userId = insertOldUser(connection, "verify_" + suffix, email);
                EmailMysqlTestDatabase.executeSqlScript(connection, MIGRATION_SQL);
            }

            RecordingLog logs = new RecordingLog();
            SysUserEmailMigrationService service = createService(database, crypto, 10, logs);
            assertThat(service.encrypt().success()).as("logs=%s", logs.entries()).isTrue();
            assertThat(service.verify().success()).isTrue();

            String cipher;
            String hash;
            try (Connection connection = database.openConnection()) {
                RawUser row = readRow(connection, userId);
                cipher = row.email();
                hash = row.emailHash();

                updateEmail(connection, userId, tamper(cipher), hash);
                SysUserEmailMigrationService.Result tampered = service.verify();
                assertThat(tampered.success()).isFalse();
                assertThat(logs.entries()).anyMatch(entry ->
                        Long.valueOf(userId).equals(entry.userId())
                                && "DECRYPT_FAILED".equals(entry.result()));

                updateEmail(connection, userId, cipher, "0".repeat(64));
                SysUserEmailMigrationService.Result badHash = service.verify();
                assertThat(badHash.success()).isFalse();
                assertThat(logs.entries()).anyMatch(entry ->
                        Long.valueOf(userId).equals(entry.userId())
                                && "HASH_MISMATCH".equals(entry.result()));

                updateEmail(connection, userId, email, hash);
                SysUserEmailMigrationService.Result plaintext = service.verify();
                assertThat(plaintext.success()).isFalse();
                assertThat(logs.entries()).anyMatch(entry ->
                        Long.valueOf(userId).equals(entry.userId())
                                && "PLAINTEXT".equals(entry.result()));

                updateEmail(connection, userId, cipher, hash);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("ALTER TABLE sys_user DROP INDEX uk_sys_user_email_hash");
                }
                SysUserEmailMigrationService.Result missingIndex = service.verify();
                assertThat(missingIndex.success()).isFalse();
                assertThat(missingIndex.result()).isEqualTo("SCHEMA_INVALID");
                try (Statement statement = connection.createStatement()) {
                    statement.execute("ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email_hash (email_hash)");
                }
            }

            String wrongKey = randomKey();
            EmailFieldCryptoService wrongCrypto =
                    EmailFieldCryptoService.forKeys(wrongKey, indexKey);
            RecordingLog wrongKeyLogs = new RecordingLog();
            SysUserEmailMigrationService wrongService =
                    createService(database, wrongCrypto, 10, wrongKeyLogs);
            SysUserEmailMigrationService.Result wrongKeyResult = wrongService.verify();
            assertThat(wrongKeyResult.success()).isFalse();
            assertThat(wrongKeyLogs.entries()).anyMatch(entry ->
                    Long.valueOf(userId).equals(entry.userId())
                            && "DECRYPT_FAILED".equals(entry.result()));
            assertLogsContainNoSecrets(wrongKeyLogs, List.of(
                    encryptKey,
                    indexKey,
                    wrongKey,
                    email,
                    cipher
            ));
            assertThat(service.verify().success()).isTrue();
        }
    }

    @Test
    void encryptRejectsDuplicateNormalizedEmailAndResumesAfterDataIsFixed() throws Exception {
        try (EmailMysqlTestDatabase database = EmailMysqlTestDatabase.create()) {
            String encryptKey = randomKey();
            String indexKey = randomKey();
            EmailFieldCryptoService crypto = EmailFieldCryptoService.forKeys(encryptKey, indexKey);
            String suffix = EmailMysqlTestDatabase.randomSuffix();
            String email = "duplicate-" + suffix + "@example.test";
            String duplicateWithLeadingSpace = " " + email;
            String fixedEmail = "fixed-" + suffix + "@example.test";

            long firstUserId;
            long secondUserId;
            try (Connection connection = database.openConnection()) {
                createOldSchema(connection);
                firstUserId = insertOldUser(connection, "dup_a_" + suffix, email);
                secondUserId = insertOldUser(
                        connection,
                        "dup_b_" + suffix,
                        duplicateWithLeadingSpace
                );
                EmailMysqlTestDatabase.executeSqlScript(connection, MIGRATION_SQL);
            }

            RecordingLog logs = new RecordingLog();
            SysUserEmailMigrationService service = createService(database, crypto, 2, logs);
            SysUserEmailMigrationService.Result failed = service.encrypt();
            assertThat(failed.success()).isFalse();
            assertThat(failed.failed()).as("result=%s logs=%s", failed, logs.entries()).isEqualTo(1);
            assertThat(logs.entries()).anyMatch(entry ->
                    Long.valueOf(secondUserId).equals(entry.userId())
                            && "DUPLICATE_HASH".equals(entry.result()));

            try (Connection connection = database.openConnection()) {
                RawUser first = readRow(connection, firstUserId);
                RawUser second = readRow(connection, secondUserId);
                assertThat(first.email()).startsWith("v1:");
                assertThat(second.email()).isEqualTo(duplicateWithLeadingSpace);

                updateEmail(connection, secondUserId, fixedEmail, null);
            }

            SysUserEmailMigrationService.Result resumed = service.encrypt();
            assertThat(resumed.success()).isTrue();
            assertThat(resumed.failed()).isZero();
            assertThat(service.verify().success()).isTrue();

            try (Connection connection = database.openConnection()) {
                assertEncryptedRow(connection, firstUserId, email, crypto);
                assertEncryptedRow(connection, secondUserId, fixedEmail, crypto);
            }
            assertLogsContainNoSecrets(logs, List.of(
                    encryptKey,
                    indexKey,
                    email,
                    duplicateWithLeadingSpace,
                    fixedEmail
            ));
        }
    }
    private static SysUserEmailMigrationService createService(
            EmailMysqlTestDatabase database,
            EmailFieldCryptoService crypto,
            int batchSize,
            SysUserEmailMigrationService.MigrationLog log
    ) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(database.jdbcUrl());
        dataSource.setUsername(database.user());
        dataSource.setPassword(database.password());
        return new SysUserEmailMigrationService(
                new JdbcTemplate(dataSource),
                new DataSourceTransactionManager(dataSource),
                crypto,
                batchSize,
                log
        );
    }

    private static Map<String, String> commandEnvironment(
            EmailMysqlTestDatabase database,
            String encryptKey,
            String indexKey
    ) {
        Map<String, String> environment = new HashMap<>();
        environment.put("SPRING_DATASOURCE_URL", database.jdbcUrl());
        environment.put("SPRING_DATASOURCE_USERNAME", database.user());
        environment.put("SPRING_DATASOURCE_PASSWORD", database.password());
        environment.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, encryptKey);
        environment.put(EmailFieldCryptoService.INDEX_KEY_ENV, indexKey);
        return environment;
    }

    private static void createOldSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE sys_user (
                      id BIGINT NOT NULL AUTO_INCREMENT,
                      username VARCHAR(32) NOT NULL,
                      real_name VARCHAR(32) NOT NULL,
                      password_hash VARCHAR(100) NOT NULL,
                      email VARCHAR(128) NULL,
                      student_no VARCHAR(20) NULL,
                      status TINYINT NOT NULL DEFAULT 1,
                      created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      created_by BIGINT NOT NULL DEFAULT 0,
                      updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                      deleted TINYINT NOT NULL DEFAULT 0,
                      version INT NOT NULL DEFAULT 0,
                      PRIMARY KEY (id),
                      UNIQUE KEY uk_sys_user_username (username),
                      UNIQUE KEY uk_sys_user_email (email)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
                    """);
        }
    }

    private static long insertOldUser(Connection connection, String username, String email)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                """
                INSERT INTO sys_user
                    (username, real_name, password_hash, email, status, created_by, deleted, version)
                VALUES (?, '迁移测试用户', 'x', ?, 1, 0, 0, 0)
                """,
                Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, username);
            statement.setString(2, email);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("未返回 sys_user.id");
                }
                return keys.getLong(1);
            }
        }
    }

    private static long insertEncryptedUser(
            Connection connection,
            String username,
            String plaintext,
            EmailFieldCryptoService crypto
    ) throws SQLException {
        long userId = insertOldUser(connection, username, null);
        updateEmail(
                connection,
                userId,
                crypto.encrypt(plaintext),
                crypto.blindIndex(plaintext)
        );
        return userId;
    }

    private static void updateEmail(
            Connection connection,
            long userId,
            String email,
            String emailHash
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE sys_user SET email = ?, email_hash = ? WHERE id = ?")) {
            statement.setString(1, email);
            statement.setString(2, emailHash);
            statement.setLong(3, userId);
            statement.executeUpdate();
        }
    }

    private static RawUser readRow(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT email, email_hash FROM sys_user WHERE id = ?")) {
            statement.setLong(1, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("sys_user row missing");
                }
                return new RawUser(
                        resultSet.getString("email"),
                        resultSet.getString("email_hash")
                );
            }
        }
    }

    private static String readEmail(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT email FROM sys_user WHERE id = ?")) {
            statement.setLong(1, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("sys_user row missing");
                }
                return resultSet.getString("email");
            }
        }
    }

    private static void assertEncryptedRow(
            Connection connection,
            long userId,
            String plaintext,
            EmailFieldCryptoService crypto
    ) throws SQLException {
        RawUser row = readRow(connection, userId);
        assertThat(row.email()).startsWith("v1:");
        assertThat(row.email()).isNotEqualTo(plaintext);
        assertThat(crypto.decrypt(row.email())).isEqualTo(plaintext);
        assertThat(row.emailHash()).isEqualTo(crypto.blindIndex(plaintext));
    }

    private static void assertPlaintextRow(
            Connection connection,
            long userId,
            String plaintext
    ) throws SQLException {
        assertThat(readEmail(connection, userId)).isEqualTo(plaintext);
    }

    private static void assertTargetSchema(Connection connection) throws SQLException {
        assertThat(columnDataType(connection, "email")).isEqualTo("varchar");
        assertThat(columnMaxLength(connection, "email")).isEqualTo(1024L);
        assertThat(columnDataType(connection, "email_hash")).isEqualTo("char");
        assertThat(columnMaxLength(connection, "email_hash")).isEqualTo(64L);
        assertThat(columnCharset(connection, "email_hash")).isEqualTo("ascii");
        assertThat(columnCollation(connection, "email_hash")).isEqualTo("ascii_bin");
        assertThat(indexColumns(connection, "uk_sys_user_email_hash"))
                .containsExactly("email_hash");
        assertThat(indexUnique(connection, "uk_sys_user_email_hash")).isTrue();
        assertThat(indexColumns(connection, "uk_sys_user_email")).isEmpty();
    }

    private static void assertRolledBackSchema(Connection connection) throws SQLException {
        assertThat(columnDataType(connection, "email")).isEqualTo("varchar");
        assertThat(columnMaxLength(connection, "email")).isEqualTo(128L);
        assertThat(columnExists(connection, "email_hash")).isFalse();
        assertThat(indexColumns(connection, "uk_sys_user_email")).containsExactly("email");
        assertThat(indexUnique(connection, "uk_sys_user_email")).isTrue();
        assertThat(indexColumns(connection, "uk_sys_user_email_hash")).isEmpty();
    }

    private static boolean columnExists(Connection connection, String columnName)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT COUNT(*)
                  FROM information_schema.columns
                 WHERE table_schema = DATABASE()
                   AND table_name = 'sys_user'
                   AND column_name = ?
                """)) {
            statement.setString(1, columnName);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getInt(1) == 1;
            }
        }
    }

    private static String columnDataType(Connection connection, String columnName)
            throws SQLException {
        return columnAttribute(connection, columnName, "DATA_TYPE");
    }

    private static String columnCharset(Connection connection, String columnName)
            throws SQLException {
        return columnAttribute(connection, columnName, "CHARACTER_SET_NAME");
    }

    private static String columnCollation(Connection connection, String columnName)
            throws SQLException {
        return columnAttribute(connection, columnName, "COLLATION_NAME");
    }

    private static long columnMaxLength(Connection connection, String columnName)
            throws SQLException {
        String value = columnAttribute(connection, columnName, "CHARACTER_MAXIMUM_LENGTH");
        return Long.parseLong(value);
    }

    private static String columnAttribute(
            Connection connection,
            String columnName,
            String attribute
    ) throws SQLException {
        if (!List.of("DATA_TYPE", "CHARACTER_SET_NAME", "COLLATION_NAME",
                "CHARACTER_MAXIMUM_LENGTH").contains(attribute)) {
            throw new IllegalArgumentException("unsupported column attribute");
        }
        String sql = "SELECT " + attribute + " FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'sys_user' "
                + "AND column_name = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, columnName);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("column missing");
                }
                return resultSet.getString(1);
            }
        }
    }

    private static List<String> indexColumns(Connection connection, String indexName)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT COLUMN_NAME
                  FROM information_schema.statistics
                 WHERE table_schema = DATABASE()
                   AND table_name = 'sys_user'
                   AND index_name = ?
                 ORDER BY SEQ_IN_INDEX
                """)) {
            statement.setString(1, indexName);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<String> columns = new ArrayList<>();
                while (resultSet.next()) {
                    columns.add(resultSet.getString(1));
                }
                return columns;
            }
        }
    }

    private static boolean indexUnique(Connection connection, String indexName)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT NON_UNIQUE
                  FROM information_schema.statistics
                 WHERE table_schema = DATABASE()
                   AND table_name = 'sys_user'
                   AND index_name = ?
                 ORDER BY SEQ_IN_INDEX
                 LIMIT 1
                """)) {
            statement.setString(1, indexName);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() && resultSet.getInt(1) == 0;
            }
        }
    }

    private static void assertLogsContainNoSecrets(
            RecordingLog logs,
            List<String> secrets
    ) {
        for (LogEntry entry : logs.entries()) {
            String serialized = entry.batch() + "|" + entry.count() + "|"
                    + entry.userId() + "|" + entry.result();
            for (String secret : secrets) {
                if (secret != null && !secret.isBlank()) {
                    assertThat(serialized).doesNotContain(secret);
                }
            }
            assertThat(entry.result()).matches("[A-Z0-9_]+");
        }
    }

    private static String tamper(String ciphertext) {
        String[] parts = ciphertext.split(":", 3);
        byte[] encrypted = Base64.getDecoder().decode(parts[2]);
        encrypted[encrypted.length - 1] ^= 0x01;
        return parts[0] + ":" + parts[1] + ":" + Base64.getEncoder().encodeToString(encrypted);
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static Path resolveMigrationSql() {
        Path direct = Path.of("docs", "sql", "2026-12-19-sys-user-email-encryption.sql");
        if (Files.exists(direct)) {
            return direct.toAbsolutePath().normalize();
        }
        Path fromBackend = Path.of("..", "docs", "sql", "2026-12-19-sys-user-email-encryption.sql");
        if (Files.exists(fromBackend)) {
            return fromBackend.toAbsolutePath().normalize();
        }
        throw new IllegalStateException("找不到 sys_user.email 迁移 SQL");
    }

    private record RawUser(String email, String emailHash) {
    }

    private record LogEntry(int batch, long count, Long userId, String result) {
    }

    private static final class RecordingLog
            implements SysUserEmailMigrationService.MigrationLog {

        private final List<LogEntry> entries = new ArrayList<>();

        @Override
        public synchronized void record(int batch, long count, Long userId, String result) {
            entries.add(new LogEntry(batch, count, userId, result));
        }

        synchronized List<LogEntry> entries() {
            return List.copyOf(entries);
        }
    }
}
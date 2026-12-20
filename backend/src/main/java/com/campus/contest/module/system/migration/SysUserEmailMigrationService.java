package com.campus.contest.module.system.migration;

import com.campus.contest.module.system.crypto.EmailFieldCryptoException;
import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * sys_user.email 加密迁移服务。
 *
 * <p>支持 encrypt、verify、rollback 三个可重复执行的操作。所有日志只通过
 * {@link MigrationLog} 记录批次号、数量、用户 ID 和结果，不输出邮箱明文、
 * 邮箱密文、盲索引或密钥。</p>
 */
public class SysUserEmailMigrationService {

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    private static final String LOCK_NAME = "sys_user_email_field_encryption_migration";
    private static final String OLD_EMAIL_INDEX = "uk_sys_user_email";
    private static final String NEW_EMAIL_HASH_INDEX = "uk_sys_user_email_hash";
    private static final int OLD_EMAIL_MAX_LENGTH = 128;
    private static final int NEW_EMAIL_MAX_LENGTH = 1024;
    private static final int EMAIL_HASH_LENGTH = 64;

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final EmailFieldCryptoService cryptoService;
    private final int batchSize;
    private final MigrationLog log;

    public SysUserEmailMigrationService(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            EmailFieldCryptoService cryptoService,
            int batchSize,
            MigrationLog log
    ) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize 必须大于 0");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.cryptoService = cryptoService;
        this.batchSize = batchSize;
        this.log = log;
    }

    public Result encrypt() {
        return withMigrationLock(this::encryptLocked);
    }

    private Result encryptLocked() {
        try {
            ensureEncryptionSchema();

            long lastId = 0L;
            int batchNo = 0;
            long processed = 0;
            long failed = 0;
            while (true) {
                List<EmailRow> rows = loadBatch(lastId, true);
                if (rows.isEmpty()) {
                    break;
                }
                batchNo++;
                boolean batchFailed = false;
                for (EmailRow row : rows) {
                    processed++;
                    String result;
                    try {
                        result = encryptRow(row);
                    } catch (DuplicateKeyException exception) {
                        result = "DUPLICATE_HASH";
                    } catch (EmailFieldCryptoException exception) {
                        result = "ENCRYPT_FAILED";
                    } catch (RuntimeException exception) {
                        result = FAILED;
                    }
                    if (!SUCCESS.equals(result)) {
                        failed++;
                        batchFailed = true;
                        log.record(batchNo, 1, row.id(), result);
                    }
                    lastId = row.id();
                }
                log.record(batchNo, rows.size(), null, batchFailed ? FAILED : SUCCESS);
            }

            if (failed > 0) {
                log.record(batchNo, processed, null, FAILED);
                return new Result(false, batchNo, processed, failed, FAILED);
            }

            dropOldEmailIndexIfExists();
            log.record(batchNo, processed, null, SUCCESS);
            return new Result(true, batchNo, processed, 0, SUCCESS);
        } catch (MigrationException exception) {
            log.record(0, 0, null, exception.result);
            return new Result(false, 0, 0, 0, exception.result);
        } catch (RuntimeException exception) {
            log.record(0, 0, null, FAILED);
            return new Result(false, 0, 0, 0, FAILED);
        }
    }

    public Result verify() {
        return withMigrationLock(this::verifyLocked);
    }

    private Result verifyLocked() {
        try {
            if (!verifySchema()) {
                log.record(0, 0, null, "SCHEMA_INVALID");
                return new Result(false, 0, 0, 0, "SCHEMA_INVALID");
            }

            long lastId = 0L;
            int batchNo = 0;
            long processed = 0;
            long failed = 0;
            Set<String> seenHashes = new HashSet<>();
            Set<String> seenEmails = new HashSet<>();

            while (true) {
                List<EmailRow> rows = loadBatch(lastId, true);
                if (rows.isEmpty()) {
                    break;
                }
                batchNo++;
                boolean batchFailed = false;
                for (EmailRow row : rows) {
                    processed++;
                    String result = verifyRow(row, seenHashes, seenEmails);
                    if (!SUCCESS.equals(result)) {
                        failed++;
                        batchFailed = true;
                        log.record(batchNo, 1, row.id(), result);
                    }
                    lastId = row.id();
                }
                log.record(batchNo, rows.size(), null, batchFailed ? FAILED : SUCCESS);
            }

            Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_user", Long.class);
            long totalRows = total == null ? 0L : total;
            if (processed != totalRows) {
                failed++;
                log.record(batchNo, processed, null, "COUNT_MISMATCH");
            }

            if (failed > 0) {
                log.record(batchNo, processed, null, FAILED);
                return new Result(false, batchNo, processed, failed, FAILED);
            }
            log.record(batchNo, processed, null, SUCCESS);
            return new Result(true, batchNo, processed, 0, SUCCESS);
        } catch (RuntimeException exception) {
            log.record(0, 0, null, FAILED);
            return new Result(false, 0, 0, 0, FAILED);
        }
    }

    public Result rollback() {
        return withMigrationLock(this::rollbackLocked);
    }

    private Result rollbackLocked() {
        try {
            if (!tableExists("sys_user") || getColumn("email") == null) {
                log.record(0, 0, null, "SCHEMA_INVALID");
                return new Result(false, 0, 0, 0, "SCHEMA_INVALID");
            }
            boolean hasHashColumn = getColumn("email_hash") != null;
            Set<String> seenEmails = new HashSet<>();
            long lastId = 0L;
            int batchNo = 0;
            long processed = 0;
            long failed = 0;

            while (true) {
                List<EmailRow> rows = loadBatch(lastId, hasHashColumn);
                if (rows.isEmpty()) {
                    break;
                }
                batchNo++;
                boolean batchFailed = false;
                for (EmailRow row : rows) {
                    processed++;
                    String result = inspectRollbackRow(row, seenEmails);
                    if (!SUCCESS.equals(result)) {
                        failed++;
                        batchFailed = true;
                        log.record(batchNo, 1, row.id(), result);
                    }
                    lastId = row.id();
                }
                log.record(batchNo, rows.size(), null, batchFailed ? FAILED : SUCCESS);
            }

            if (failed > 0) {
                log.record(batchNo, processed, null, FAILED);
                return new Result(false, batchNo, processed, failed, FAILED);
            }

            lastId = 0L;
            long updated = 0;
            while (true) {
                List<EmailRow> rows = loadBatch(lastId, hasHashColumn);
                if (rows.isEmpty()) {
                    break;
                }
                batchNo++;
                boolean batchFailed = false;
                for (EmailRow row : rows) {
                    updated++;
                    String result;
                    try {
                        result = rollbackRow(row, hasHashColumn);
                    } catch (EmailFieldCryptoException exception) {
                        result = "DECRYPT_FAILED";
                    } catch (RuntimeException exception) {
                        result = FAILED;
                    }
                    if (!SUCCESS.equals(result)) {
                        failed++;
                        batchFailed = true;
                        log.record(batchNo, 1, row.id(), result);
                        log.record(batchNo, updated, null, FAILED);
                        return new Result(false, batchNo, processed, failed, FAILED);
                    }
                    lastId = row.id();
                }
                log.record(batchNo, rows.size(), null, batchFailed ? FAILED : SUCCESS);
            }

            dropHashIndexIfExists();
            if (getColumn("email_hash") != null) {
                jdbcTemplate.execute("ALTER TABLE sys_user DROP COLUMN email_hash");
            }
            ColumnMeta emailColumn = getColumn("email");
            if (emailColumn == null
                    || !"varchar".equalsIgnoreCase(emailColumn.dataType())
                    || emailColumn.maxLength() == null
                    || emailColumn.maxLength() != OLD_EMAIL_MAX_LENGTH) {
                jdbcTemplate.execute(
                        "ALTER TABLE sys_user MODIFY COLUMN email VARCHAR(128) NULL COMMENT '登录邮箱'"
                );
            }
            if (!indexExists(OLD_EMAIL_INDEX)) {
                try {
                    jdbcTemplate.execute("ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email (email)");
                } catch (DataAccessException exception) {
                    log.record(batchNo, processed, null, "OLD_INDEX_FAILED");
                    return new Result(false, batchNo, processed, failed + 1, "OLD_INDEX_FAILED");
                }
            }

            log.record(batchNo, processed, null, SUCCESS);
            return new Result(true, batchNo, processed, 0, SUCCESS);
        } catch (RuntimeException exception) {
            log.record(0, 0, null, FAILED);
            return new Result(false, 0, 0, 0, FAILED);
        }
    }

    private String encryptRow(EmailRow row) {
        if (row.email() == null) {
            if (row.emailHash() != null) {
                Integer updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                        "UPDATE sys_user SET email_hash = NULL WHERE id = ?",
                        row.id()
                ));
                return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
            }
            return SUCCESS;
        }
        if (cryptoService.isEncryptedValue(row.email())) {
            return SUCCESS;
        }
        if (row.email().isBlank()) {
            Integer updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                    "UPDATE sys_user SET email = NULL, email_hash = NULL WHERE id = ? AND email = ?",
                    row.id(),
                    row.email()
            ));
            return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
        }

        String encrypted = cryptoService.encrypt(row.email());
        String emailHash = cryptoService.blindIndex(row.email());
        Integer updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                "UPDATE sys_user SET email = ?, email_hash = ? WHERE id = ? AND email = ?",
                encrypted,
                emailHash,
                row.id(),
                row.email()
        ));
        return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
    }

    private String verifyRow(
            EmailRow row,
            Set<String> seenHashes,
            Set<String> seenEmails
    ) {
        if (row.email() == null) {
            return row.emailHash() == null ? SUCCESS : "HASH_PRESENT_FOR_NULL_EMAIL";
        }
        if (row.email().isBlank() || !cryptoService.isEncryptedValue(row.email())) {
            return "PLAINTEXT";
        }

        String plaintext;
        try {
            plaintext = cryptoService.decrypt(row.email());
        } catch (EmailFieldCryptoException exception) {
            return "DECRYPT_FAILED";
        }
        if (plaintext == null || plaintext.isBlank()) {
            return "EMPTY_PLAINTEXT";
        }

        String expectedHash = cryptoService.blindIndex(plaintext);
        if (expectedHash == null || !expectedHash.equals(row.emailHash())) {
            return "HASH_MISMATCH";
        }
        if (!seenHashes.add(row.emailHash())) {
            return "DUPLICATE_HASH";
        }
        if (!seenEmails.add(cryptoService.normalizeEmail(plaintext))) {
            return "DUPLICATE_EMAIL";
        }
        return SUCCESS;
    }

    private String inspectRollbackRow(EmailRow row, Set<String> seenEmails) {
        if (row.email() == null) {
            return SUCCESS;
        }
        String plaintext;
        if (cryptoService.isEncryptedValue(row.email())) {
            try {
                plaintext = cryptoService.decrypt(row.email());
            } catch (EmailFieldCryptoException exception) {
                return "DECRYPT_FAILED";
            }
            if (plaintext == null) {
                return "DECRYPT_FAILED";
            }
        } else {
            plaintext = row.email();
        }

        if (plaintext.codePointCount(0, plaintext.length()) > OLD_EMAIL_MAX_LENGTH) {
            return "TOO_LONG";
        }
        if (!seenEmails.add(cryptoService.normalizeEmail(plaintext))) {
            return "DUPLICATE_EMAIL";
        }
        return SUCCESS;
    }

    private String rollbackRow(EmailRow row, boolean hasHashColumn) {
        if (row.email() == null) {
            if (hasHashColumn && row.emailHash() != null) {
                Integer updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                        "UPDATE sys_user SET email_hash = NULL WHERE id = ?",
                        row.id()
                ));
                return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
            }
            return SUCCESS;
        }
        if (cryptoService.isEncryptedValue(row.email())) {
            String plaintext = cryptoService.decrypt(row.email());
            Integer updated;
            if (hasHashColumn) {
                updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                        "UPDATE sys_user SET email = ?, email_hash = NULL WHERE id = ? AND email = ?",
                        plaintext,
                        row.id(),
                        row.email()
                ));
            } else {
                updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                        "UPDATE sys_user SET email = ? WHERE id = ? AND email = ?",
                        plaintext,
                        row.id(),
                        row.email()
                ));
            }
            return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
        }
        if (hasHashColumn && row.emailHash() != null) {
            Integer updated = transactionTemplate.execute(status -> jdbcTemplate.update(
                    "UPDATE sys_user SET email_hash = NULL WHERE id = ?",
                    row.id()
            ));
            return updated != null && updated == 1 ? SUCCESS : "CONFLICT";
        }
        return SUCCESS;
    }

    private void ensureEncryptionSchema() {
        if (!tableExists("sys_user")) {
            throw new MigrationException("TABLE_MISSING");
        }

        ColumnMeta emailColumn = getColumn("email");
        if (emailColumn == null) {
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user ADD COLUMN email VARCHAR(1024) NULL COMMENT '登录邮箱密文' AFTER password_hash"
            );
        }

        ColumnMeta hashColumn = getColumn("email_hash");
        if (hashColumn == null) {
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user ADD COLUMN email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL "
                            + "COMMENT '邮箱 HMAC-SHA256 盲索引' AFTER email"
            );
        } else if (!"char".equalsIgnoreCase(hashColumn.dataType())
                || hashColumn.maxLength() == null
                || hashColumn.maxLength() != EMAIL_HASH_LENGTH
                || !"ascii".equalsIgnoreCase(hashColumn.charset())
                || !"ascii_bin".equalsIgnoreCase(hashColumn.collation())) {
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user MODIFY COLUMN email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL "
                            + "COMMENT '邮箱 HMAC-SHA256 盲索引'"
            );
        }

        List<IndexColumn> hashIndex = indexColumns(NEW_EMAIL_HASH_INDEX);
        if (hashIndex.isEmpty()) {
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email_hash (email_hash)"
            );
        } else if (hashIndex.size() != 1
                || !hashIndex.get(0).unique()
                || !"email_hash".equalsIgnoreCase(hashIndex.get(0).columnName())) {
            jdbcTemplate.execute("ALTER TABLE sys_user DROP INDEX uk_sys_user_email_hash");
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email_hash (email_hash)"
            );
        }

        // 旧索引位于 VARCHAR(128) 上，必须先移除，避免扩展到 VARCHAR(1024) 时触发
        // MySQL utf8mb4 索引键长度上限（3072 字节）。
        dropOldEmailIndexIfExists();

        emailColumn = getColumn("email");
        if (emailColumn == null
                || !"varchar".equalsIgnoreCase(emailColumn.dataType())
                || emailColumn.maxLength() == null
                || emailColumn.maxLength() != NEW_EMAIL_MAX_LENGTH) {
            jdbcTemplate.execute(
                    "ALTER TABLE sys_user MODIFY COLUMN email VARCHAR(1024) NULL COMMENT '登录邮箱密文'"
            );
        }
    }

    private boolean verifySchema() {
        if (!tableExists("sys_user")) {
            return false;
        }
        ColumnMeta emailColumn = getColumn("email");
        if (emailColumn == null
                || !"varchar".equalsIgnoreCase(emailColumn.dataType())
                || emailColumn.maxLength() == null
                || emailColumn.maxLength() != NEW_EMAIL_MAX_LENGTH) {
            return false;
        }
        ColumnMeta hashColumn = getColumn("email_hash");
        if (hashColumn == null
                || !"char".equalsIgnoreCase(hashColumn.dataType())
                || hashColumn.maxLength() == null
                || hashColumn.maxLength() != EMAIL_HASH_LENGTH
                || !"ascii".equalsIgnoreCase(hashColumn.charset())
                || !"ascii_bin".equalsIgnoreCase(hashColumn.collation())) {
            return false;
        }
        List<IndexColumn> hashIndex = indexColumns(NEW_EMAIL_HASH_INDEX);
        if (hashIndex.size() != 1
                || !hashIndex.get(0).unique()
                || !"email_hash".equalsIgnoreCase(hashIndex.get(0).columnName())) {
            return false;
        }
        return !indexExists(OLD_EMAIL_INDEX);
    }

    private List<EmailRow> loadBatch(long lastId, boolean includeHash) {
        String hashExpression = includeHash ? "email_hash" : "NULL AS email_hash";
        String sql = "SELECT id, email, " + hashExpression
                + " FROM sys_user WHERE id > ? ORDER BY id LIMIT ?";
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new EmailRow(
                        rs.getLong("id"),
                        rs.getString("email"),
                        rs.getString("email_hash")
                ),
                lastId,
                batchSize
        );
    }

    private boolean tableExists(String tableName) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                  FROM information_schema.tables
                 WHERE table_schema = DATABASE()
                   AND table_name = ?
                """,
                Integer.class,
                tableName
        );
        return count != null && count > 0;
    }

    private ColumnMeta getColumn(String columnName) {
        List<ColumnMeta> columns = jdbcTemplate.query(
                """
                SELECT DATA_TYPE AS data_type,
                       CHARACTER_MAXIMUM_LENGTH AS max_length,
                       CHARACTER_SET_NAME AS charset_name,
                       COLLATION_NAME AS collation_name
                  FROM information_schema.columns
                 WHERE table_schema = DATABASE()
                   AND table_name = 'sys_user'
                   AND column_name = ?
                """,
                (rs, rowNum) -> {
                    long maxLength = rs.getLong("max_length");
                    Long nullableLength = rs.wasNull() ? null : maxLength;
                    return new ColumnMeta(
                            rs.getString("data_type"),
                            nullableLength,
                            rs.getString("charset_name"),
                            rs.getString("collation_name")
                    );
                },
                columnName
        );
        return columns.isEmpty() ? null : columns.get(0);
    }

    private List<IndexColumn> indexColumns(String indexName) {
        return jdbcTemplate.query(
                """
                SELECT NON_UNIQUE AS non_unique,
                       COLUMN_NAME AS column_name
                  FROM information_schema.statistics
                 WHERE table_schema = DATABASE()
                   AND table_name = 'sys_user'
                   AND index_name = ?
                 ORDER BY SEQ_IN_INDEX
                """,
                (rs, rowNum) -> new IndexColumn(
                        rs.getInt("non_unique") == 0,
                        rs.getString("column_name")
                ),
                indexName
        );
    }

    private boolean indexExists(String indexName) {
        return !indexColumns(indexName).isEmpty();
    }

    private void dropOldEmailIndexIfExists() {
        if (indexExists(OLD_EMAIL_INDEX)) {
            jdbcTemplate.execute("ALTER TABLE sys_user DROP INDEX uk_sys_user_email");
        }
    }

    private void dropHashIndexIfExists() {
        if (indexExists(NEW_EMAIL_HASH_INDEX)) {
            jdbcTemplate.execute("ALTER TABLE sys_user DROP INDEX uk_sys_user_email_hash");
        }
    }

    private Result withMigrationLock(Supplier<Result> action) {
        try {
            return jdbcTemplate.execute((ConnectionCallback<Result>) connection -> {
                if (!acquireMigrationLock(connection)) {
                    return fail(0, 0, 0, "LOCKED");
                }
                try {
                    return action.get();
                } finally {
                    releaseMigrationLock(connection);
                }
            });
        } catch (RuntimeException exception) {
            log.record(0, 0, null, FAILED);
            return new Result(false, 0, 0, 0, FAILED);
        }
    }

    private boolean acquireMigrationLock(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT GET_LOCK('" + LOCK_NAME + "', 0)")) {
            return resultSet.next() && resultSet.getInt(1) == 1;
        }
    }

    private void releaseMigrationLock(Connection connection) {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT RELEASE_LOCK('" + LOCK_NAME + "')")) {
            resultSet.next();
        } catch (SQLException ignored) {
            // 释放失败不影响命令退出；连接关闭时 MySQL 会自动释放命名锁。
        }
    }

    private Result fail(int batches, long processed, long failed, String result) {
        log.record(batches, processed, null, result);
        return new Result(false, batches, processed, failed, result);
    }

    @FunctionalInterface
    public interface MigrationLog {
        void record(int batch, long count, Long userId, String result);
    }

    public record Result(boolean success, int batches, long processed, long failed, String result) {
    }

    private record EmailRow(long id, String email, String emailHash) {
    }

    private record ColumnMeta(
            String dataType,
            Long maxLength,
            String charset,
            String collation
    ) {
    }

    private record IndexColumn(boolean unique, String columnName) {
    }

    private static final class MigrationException extends RuntimeException {

        private final String result;

        private MigrationException(String result) {
            super(result);
            this.result = result;
        }
    }
}

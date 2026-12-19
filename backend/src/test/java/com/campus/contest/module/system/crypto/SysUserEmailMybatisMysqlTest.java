package com.campus.contest.module.system.crypto;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.config.SysUserEmailMybatisConfig;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.service.AuthUserLookupService;
import com.campus.contest.support.EmailMysqlTestDatabase;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真实 MyBatis-Plus Mapper 对 sys_user.email 的透明加密、解密和盲索引查询回归。
 *
 * <p>只在显式开启 RUN_EMAIL_FIELD_MYSQL_TESTS 时运行，并使用隔离的临时 MySQL 库。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_EMAIL_FIELD_MYSQL_TESTS", matches = "true")
class SysUserEmailMybatisMysqlTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void mapperWritesCiphertextAndReadsDecryptedEmailForLookupAndManagementQueries() throws Exception {
        try (EmailMysqlTestDatabase database = EmailMysqlTestDatabase.create()) {
            EmailFieldCryptoService crypto = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
            String suffix = EmailMysqlTestDatabase.randomSuffix();
            String email = "mapper-" + suffix + "@example.test";
            String username = "mapper_" + suffix;

            try (Connection connection = database.openConnection()) {
                createTargetSchema(connection);
            }

            SqlSessionFactory factory = createFactory(database, crypto);
            try (SqlSession session = factory.openSession(true)) {
                SysUserMapper mapper = session.getMapper(SysUserMapper.class);
                SysUserDO user = newUser(username, email, crypto);
                assertThat(mapper.insert(user)).isEqualTo(1);
                long userId = user.getId();
                assertThat(userId).isNotNull();

                String rawCipher;
                try (Connection connection = database.openConnection()) {
                    RawEmail raw = readRaw(connection, userId);
                    rawCipher = raw.email();
                    assertThat(raw.email()).startsWith("v1:");
                    assertThat(raw.email()).isNotEqualTo(email);
                    assertThat(crypto.decrypt(raw.email())).isEqualTo(email);
                    assertThat(raw.emailHash()).isEqualTo(crypto.blindIndex(email));
                }

                SysUserDO loaded = mapper.selectById(userId);
                assertThat(loaded.getEmail()).isEqualTo(email);
                assertThat(loaded.getEmailHash()).isEqualTo(crypto.blindIndex(email));

                List<SysUserDO> listed = mapper.selectList(
                        Wrappers.<SysUserDO>lambdaQuery()
                                .eq(SysUserDO::getUsername, username)
                );
                assertThat(listed).singleElement()
                        .extracting(SysUserDO::getEmail)
                        .isEqualTo(email);

                Page<SysUserDO> page = mapper.selectPage(
                        new Page<>(1, 10),
                        Wrappers.<SysUserDO>lambdaQuery()
                                .eq(SysUserDO::getUsername, username)
                );
                assertThat(page.getRecords()).singleElement()
                        .extracting(SysUserDO::getEmail)
                        .isEqualTo(email);

                AuthUserLookupService lookupService = new AuthUserLookupService(mapper, crypto);
                assertThat(lookupService.findByEmail("  " + email.toUpperCase(Locale.ROOT) + "  "))
                        .isPresent()
                        .get()
                        .extracting(SysUserDO::getEmail)
                        .isEqualTo(email);

                SysUserDO partialUpdate = new SysUserDO();
                partialUpdate.setId(userId);
                partialUpdate.setStatus(0);
                assertThat(mapper.updateById(partialUpdate)).isEqualTo(1);
                try (Connection connection = database.openConnection()) {
                    assertThat(readRaw(connection, userId).email()).isEqualTo(rawCipher);
                }

                long nullEmailUserId;
                try (Connection connection = database.openConnection()) {
                    nullEmailUserId = insertRaw(connection, "null_" + suffix, null, null);
                }
                assertThat(mapper.selectById(nullEmailUserId).getEmail()).isNull();

                long legacyUserId;
                String legacyEmail = "legacy-" + suffix + "@example.test";
                try (Connection connection = database.openConnection()) {
                    legacyUserId = insertRaw(
                            connection,
                            "legacy_" + suffix,
                            legacyEmail,
                            crypto.blindIndex(legacyEmail)
                    );
                }
                assertThatThrownBy(() -> mapper.selectById(legacyUserId))
                        .isInstanceOf(PersistenceException.class)
                        .hasRootCauseInstanceOf(EmailFieldCryptoException.class);

                SysUserDO duplicate = newUser("duplicate_" + suffix, email, crypto);
                assertThatThrownBy(() -> mapper.insert(duplicate))
                        .hasRootCauseInstanceOf(SQLException.class);
            }
        }
    }

    private static SqlSessionFactory createFactory(
            EmailMysqlTestDatabase database,
            EmailFieldCryptoService crypto
    ) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(database.jdbcUrl());
        dataSource.setUsername(database.user());
        dataSource.setPassword(database.password());

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment(
                "sys-user-email-mysql-test",
                new JdbcTransactionFactory(),
                dataSource
        ));
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        configuration.addInterceptor(interceptor);
        new SysUserEmailMybatisConfig(crypto)
                .sysUserEmailTypeHandlerCustomizer()
                .customize(configuration);
        configuration.addMapper(SysUserMapper.class);
        return new MybatisSqlSessionFactoryBuilder().build(configuration);
    }

    private static SysUserDO newUser(
            String username,
            String email,
            EmailFieldCryptoService crypto
    ) {
        SysUserDO user = new SysUserDO();
        user.setUsername(username);
        user.setRealName("邮箱映射测试用户");
        user.setPasswordHash("x");
        user.setEmail(email);
        user.setEmailHash(crypto.blindIndex(email));
        user.setStatus(1);
        user.setCreatedBy(0L);
        user.setUpdatedBy(0L);
        user.setDeleted(0);
        user.setVersion(0);
        return user;
    }

    private static long insertRaw(
            Connection connection,
            String username,
            String email,
            String emailHash
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                """
                INSERT INTO sys_user
                    (username, real_name, password_hash, email, email_hash, status,
                     created_by, updated_by, deleted, version)
                VALUES (?, '邮箱映射测试用户', 'x', ?, ?, 1, 0, 0, 0, 0)
                """,
                Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, username);
            statement.setString(2, email);
            statement.setString(3, emailHash);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("未返回 sys_user.id");
                }
                return keys.getLong(1);
            }
        }
    }

    private static RawEmail readRaw(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT email, email_hash FROM sys_user WHERE id = ?")) {
            statement.setLong(1, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("sys_user row missing");
                }
                return new RawEmail(
                        resultSet.getString("email"),
                        resultSet.getString("email_hash")
                );
            }
        }
    }

    private static void createTargetSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE sys_user (
                      id BIGINT NOT NULL AUTO_INCREMENT,
                      username VARCHAR(32) NOT NULL,
                      real_name VARCHAR(32) NOT NULL,
                      password_hash VARCHAR(100) NOT NULL,
                      email VARCHAR(1024) NULL,
                      email_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
                      student_no VARCHAR(20) NULL,
                      school_id BIGINT NULL,
                      school_verification_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                      school_reviewed_by BIGINT NULL,
                      school_reviewed_at DATETIME NULL,
                      school_review_reason VARCHAR(500) NULL,
                      college VARCHAR(64) NULL,
                      major VARCHAR(64) NULL,
                      grade VARCHAR(8) NULL,
                      skill_tags VARCHAR(255) NULL,
                      title VARCHAR(32) NULL,
                      research_area VARCHAR(128) NULL,
                      max_teams INT NULL DEFAULT 3,
                      status TINYINT NOT NULL DEFAULT 1,
                      created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      created_by BIGINT NOT NULL DEFAULT 0,
                      updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                      updated_by BIGINT NULL,
                      deleted TINYINT NOT NULL DEFAULT 0,
                      deleted_at DATETIME NULL,
                      version INT NOT NULL DEFAULT 0,
                      PRIMARY KEY (id),
                      UNIQUE KEY uk_sys_user_username (username),
                      UNIQUE KEY uk_sys_user_email_hash (email_hash),
                      UNIQUE KEY uk_sys_user_school_student (school_id, student_no)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
                    """);
        }
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private record RawEmail(String email, String emailHash) {
    }
}
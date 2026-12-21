package com.campus.contest.module.contest;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.module.contest.dto.EditionPublishRequest;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestMapper;
import com.campus.contest.module.contest.mapper.ContestTeamMapper;
import com.campus.contest.module.contest.mapper.ContestTopicMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.mapper.EditionSchoolQuotaMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.impl.EditionServiceImpl;
import com.campus.contest.module.contest.vo.EditionPublishVO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.EditionWorkMaterialMapper;
import com.campus.contest.module.work.service.WorkMaterialProvisioner;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.support.NewDatabaseMysqlTestDatabase;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 真实 MySQL：从空库执行 README 新库初始化清单，再走届次发布服务。 */
@EnabledIfEnvironmentVariable(named = "RUN_NEW_DATABASE_INIT_MYSQL_TESTS", matches = "true")
class NewDatabasePublishMysqlTest {

    private static final String DRAFT_EDITION_NAME = "2026年四川省软件设计赛";

    @Test
    @DisplayName("空库按 README 初始化后可直接发布草稿届次")
    void emptyDatabaseCanPublishDraftEdition() throws Exception {
        try (NewDatabaseMysqlTestDatabase database =
                     NewDatabaseMysqlTestDatabase.createAndInitialize();
             Connection connection = database.openConnection()) {
            assertThat(queryInt(connection, """
                    SELECT COUNT(*)
                      FROM information_schema.tables
                     WHERE table_schema = DATABASE()
                       AND table_name IN ('edition_work_config', 'edition_work_policy')
                    """)).isEqualTo(1);
            assertThat(queryInt(connection, """
                    SELECT COUNT(*)
                      FROM information_schema.tables
                     WHERE table_schema = DATABASE()
                       AND table_name = 'edition_work_policy'
                    """)).isZero();

            long editionId = queryLong(connection, """
                    SELECT id
                      FROM contest_edition
                     WHERE edition_name = ?
                       AND status = 0
                       AND deleted = 0
                    """, DRAFT_EDITION_NAME);
            assertThat(queryInt(connection, """
                    SELECT COUNT(*)
                      FROM edition_work_config
                     WHERE edition_id = ?
                    """, editionId)).isEqualTo(1);

            SqlSessionFactory factory = createFactory(database);
            try (SqlSession session = factory.openSession(true)) {
                EditionPublishVO result = createService(session).publish(
                        editionId,
                        publishRequest(),
                        "new-db-publish"
                );
                assertThat(result.status()).isEqualTo("REGISTERING");
            }

            assertThat(queryInt(connection,
                    "SELECT status FROM contest_edition WHERE id = ?", editionId))
                    .isEqualTo(1);
            assertThat(queryString(connection,
                    "SELECT visibility FROM contest_edition WHERE id = ?", editionId))
                    .isEqualTo("PROVINCE");
        }
    }

    private static EditionServiceImpl createService(SqlSession session) {
        ContestAuthorizationService authorizationService =
                new ContestAuthorizationService(
                        null,
                        null,
                        null,
                        session.getMapper(OrganizationMapper.class)
                ) {
                    @Override
                    public void requireContestEventManageable(ContestEditionDO edition) {
                        // 本测试只验证空库结构支撑发布事务，范围授权由授权服务测试覆盖。
                    }
                };
        CurrentUserProvider currentUserProvider = new CurrentUserProvider() {
            @Override
            public Long requireUserId() {
                return 1L;
            }

            @Override
            public String requireSessionId() {
                return "new-db-publish-session";
            }
        };
        ContestAuditService auditService = new ContestAuditService(null, null) {
            @Override
            public void record(Long operatorId, String operation, Object params) {
                // 本测试不验证审计落库，避免把审计实现耦合进空库发布验证。
            }
        };
        EditionWorkConfigMapper configMapper =
                session.getMapper(EditionWorkConfigMapper.class);
        WorkMaterialProvisioner provisioner = new WorkMaterialProvisioner(
                configMapper,
                session.getMapper(EditionWorkMaterialMapper.class)
        );
        return new EditionServiceImpl(
                session.getMapper(ContestMapper.class),
                session.getMapper(ContestEditionMapper.class),
                session.getMapper(ContestAccessMapper.class),
                session.getMapper(ContestTeamMapper.class),
                session.getMapper(EditionSchoolQuotaMapper.class),
                session.getMapper(ContestTrackMapper.class),
                session.getMapper(ContestTopicMapper.class),
                provisioner,
                session.getMapper(OrganizationMapper.class),
                authorizationService,
                TestInfrastructure.passthroughIdempotencyService(),
                currentUserProvider,
                auditService,
                TestInfrastructure.transactionTemplate()
        );
    }

    private static SqlSessionFactory createFactory(NewDatabaseMysqlTestDatabase database) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(database.jdbcUrl());
        dataSource.setUsername(database.user());
        dataSource.setPassword(database.password());

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment(
                "new-database-publish-test",
                new JdbcTransactionFactory(),
                dataSource
        ));
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        configuration.addInterceptor(interceptor);
        for (Class<?> mapper : List.of(
                ContestMapper.class,
                ContestEditionMapper.class,
                ContestAccessMapper.class,
                ContestTeamMapper.class,
                EditionSchoolQuotaMapper.class,
                ContestTrackMapper.class,
                ContestTopicMapper.class,
                OrganizationMapper.class,
                EditionWorkConfigMapper.class,
                EditionWorkMaterialMapper.class
        )) {
            configuration.addMapper(mapper);
        }
        return new MybatisSqlSessionFactoryBuilder().build(configuration);
    }

    private static EditionPublishRequest publishRequest() {
        EditionPublishRequest request = new EditionPublishRequest();
        request.setVersion(0);
        return request;
    }

    private static int queryInt(Connection connection, String sql, Object... args)
            throws SQLException {
        return Math.toIntExact(queryLong(connection, sql, args));
    }

    private static long queryLong(Connection connection, String sql, Object... args)
            throws SQLException {
        try (PreparedStatement statement = prepare(connection, sql, args);
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next()) {
                throw new IllegalStateException("查询未返回结果: " + sql);
            }
            return rows.getLong(1);
        }
    }

    private static String queryString(Connection connection, String sql, Object... args)
            throws SQLException {
        try (PreparedStatement statement = prepare(connection, sql, args);
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next()) {
                throw new IllegalStateException("查询未返回结果: " + sql);
            }
            return rows.getString(1);
        }
    }

    private static PreparedStatement prepare(
            Connection connection,
            String sql,
            Object... args
    ) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        for (int index = 0; index < args.length; index++) {
            statement.setObject(index + 1, args[index]);
        }
        return statement;
    }
}
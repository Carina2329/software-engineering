package com.campus.contest.module.team;

import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.service.impl.TrackQuotaServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 赛道名额并发防超卖。
 *
 * <p>验证方式：JUnit 5 + Spring Boot Test + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_TEAM_TRACK_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = TrackQuotaConcurrencyMysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${TEAM_TRACK_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_track_recheck?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${TEAM_TRACK_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${TEAM_TRACK_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
class TrackQuotaConcurrencyMysqlTest {

    @Autowired
    private RegistrationSupportMapper supportMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void concurrentSubmitNeverExceedsMax() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        long editionId = uniqueId();
        jdbcTemplate.update(
                """
                INSERT INTO contest_track
                    (edition_id, track_name, topic_mode, max_teams, occupied_count,
                     status, is_default, visible, sort_order, created_by, deleted, version)
                VALUES (?, ?, 'NO_TOPIC', 1, 0, 1, 0, 1, 0, 1, 0, 0)
                """,
                editionId,
                "Concurrent Track " + suffix
        );
        long trackId = jdbcTemplate.queryForObject(
                "SELECT id FROM contest_track WHERE edition_id = ?",
                Long.class,
                editionId
        );
        long firstRegistrationId = insertRegistration(editionId, trackId, suffix + "A");
        long secondRegistrationId = insertRegistration(editionId, trackId, suffix + "B");
        TrackQuotaServiceImpl service = new TrackQuotaServiceImpl(supportMapper);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(() ->
                    occupy(service, transaction, editionId, trackId, firstRegistrationId, ready, start)
            );
            Future<Boolean> second = executor.submit(() ->
                    occupy(service, transaction, editionId, trackId, secondRegistrationId, ready, start)
            );
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Boolean> outcomes = List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            );
            assertThat(outcomes).containsExactlyInAnyOrder(true, false);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT occupied_count FROM contest_track WHERE id = ?",
                    Integer.class,
                    trackId
            )).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM team_registration
                     WHERE id IN (?, ?) AND track_quota_held = 1
                    """,
                    Integer.class,
                    firstRegistrationId,
                    secondRegistrationId
            )).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            jdbcTemplate.update(
                    "DELETE FROM team_registration WHERE id IN (?, ?)",
                    firstRegistrationId,
                    secondRegistrationId
            );
            jdbcTemplate.update("DELETE FROM contest_track WHERE id = ?", trackId);
        }
    }

    private boolean occupy(
            TrackQuotaServiceImpl service,
            TransactionTemplate transaction,
            long editionId,
            long trackId,
            long registrationId,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        start.await(10, TimeUnit.SECONDS);
        try {
            transaction.execute(status -> {
                service.occupy(registrationId, editionId, trackId);
                return null;
            });
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private long insertRegistration(long editionId, long trackId, String suffix) {
        jdbcTemplate.update(
                """
                INSERT INTO team_registration
                    (team_id, edition_id, round_no, status, members_snapshot,
                     quota_held, track_id, track_name_snapshot,
                     track_quota_limited_snapshot, track_max_teams_snapshot,
                     track_quota_held, submitted_at, created_by, deleted, version)
                VALUES (?, ?, 1, 'PENDING_TEACHER',
                        CAST('[{"member_id":"1"}]' AS JSON),
                        0, ?, ?, 1, 1, 0, NOW(), 1, 0, 0)
                """,
                uniqueId(),
                editionId,
                trackId,
                "Concurrent Track " + suffix
        );
        return jdbcTemplate.queryForObject(
                "SELECT id FROM team_registration WHERE track_name_snapshot = ?",
                Long.class,
                "Concurrent Track " + suffix
        );
    }

    private long uniqueId() {
        return 8_200_000_000_000_000L
                + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.team.support.mapper")
    @Import(MybatisPlusConfig.class)
    static class TestApplication {
    }
}

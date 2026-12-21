package com.campus.contest.module.team;

import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.service.impl.SchoolQuotaServiceImpl;
import com.campus.contest.module.team.support.service.impl.TrackQuotaServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 赛道名额 MySQL 占用和释放。
 *
 * <p>验证方式：JUnit 5 + Spring Boot Test + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_TEAM_TRACK_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = TrackQuotaMysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${TEAM_TRACK_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_track_recheck?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${TEAM_TRACK_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${TEAM_TRACK_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
class TrackQuotaMysqlTest {

    @Autowired
    private RegistrationSupportMapper supportMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private TrackQuotaServiceImpl trackQuotaService;
    private SchoolQuotaServiceImpl schoolQuotaService;
    private TransactionTemplate transaction;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-01T01:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );
        trackQuotaService = new TrackQuotaServiceImpl(supportMapper);
        schoolQuotaService = new SchoolQuotaServiceImpl(supportMapper, objectMapper, clock);
        transaction = new TransactionTemplate(transactionManager);
    }

    @Test
    void schoolQuotaFailureDoesNotOccupyTrack() {
        Fixture fixture = fixture(2, 0, 1, 1);
        try {
            assertThatThrownBy(() -> transaction.execute(status -> {
                schoolQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.schoolId()
                );
                trackQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.trackId()
                );
                return null;
            })).isInstanceOf(RuntimeException.class);

            assertThat(trackOccupied(fixture.trackId())).isZero();
            assertThat(registrationTrackHeld(fixture.registrationId())).isZero();
        } finally {
            fixture.cleanup(jdbcTemplate);
        }
    }

    @Test
    void trackQuotaFailureRollsBackSchoolQuota() {
        Fixture fixture = fixture(1, 1, 5, 0);
        try {
            assertThatThrownBy(() -> transaction.execute(status -> {
                schoolQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.schoolId()
                );
                trackQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.trackId()
                );
                return null;
            })).isInstanceOf(RuntimeException.class);

            assertThat(schoolUsed(fixture.editionId(), fixture.schoolId())).isZero();
            assertThat(trackOccupied(fixture.trackId())).isEqualTo(1);
            assertThat(registrationQuotaHeld(fixture.registrationId())).isZero();
            assertThat(registrationTrackHeld(fixture.registrationId())).isZero();
        } finally {
            fixture.cleanup(jdbcTemplate);
        }
    }

    @Test
    void repeatedReleaseDecrementsEachQuotaOnce() {
        Fixture fixture = fixture(2, 0, 2, 0);
        try {
            transaction.execute(status -> {
                schoolQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.schoolId()
                );
                trackQuotaService.occupy(
                        fixture.registrationId(), fixture.editionId(), fixture.trackId()
                );
                return null;
            });
            assertThat(schoolUsed(fixture.editionId(), fixture.schoolId())).isEqualTo(1);
            assertThat(trackOccupied(fixture.trackId())).isEqualTo(1);

            transaction.execute(status -> {
                schoolQuotaService.release(fixture.registrationId());
                trackQuotaService.release(fixture.registrationId());
                return null;
            });
            transaction.execute(status -> {
                schoolQuotaService.release(fixture.registrationId());
                trackQuotaService.release(fixture.registrationId());
                return null;
            });

            assertThat(schoolUsed(fixture.editionId(), fixture.schoolId())).isZero();
            assertThat(trackOccupied(fixture.trackId())).isZero();
            assertThat(registrationQuotaHeld(fixture.registrationId())).isZero();
            assertThat(registrationTrackHeld(fixture.registrationId())).isZero();
        } finally {
            fixture.cleanup(jdbcTemplate);
        }
    }

    private Fixture fixture(
            int trackMax,
            int trackOccupied,
            int schoolMax,
            int schoolUsed
    ) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        long editionId = uniqueId();
        long schoolId = uniqueId();
        jdbcTemplate.update(
                """
                INSERT INTO contest_track
                    (edition_id, track_name, topic_mode, max_teams, occupied_count,
                     status, is_default, visible, sort_order, created_by, deleted, version)
                VALUES (?, ?, 'NO_TOPIC', ?, ?, 1, 0, 1, 0, 1, 0, 0)
                """,
                editionId,
                "Quota Track " + suffix,
                trackMax,
                trackOccupied
        );
        long trackId = jdbcTemplate.queryForObject(
                "SELECT id FROM contest_track WHERE edition_id = ? AND track_name = ?",
                Long.class,
                editionId,
                "Quota Track " + suffix
        );
        jdbcTemplate.update(
                """
                INSERT INTO edition_school_quota
                    (edition_id, school_id, max_teams, used_teams, created_by, deleted, version)
                VALUES (?, ?, ?, ?, 1, 0, 0)
                """,
                editionId,
                schoolId,
                schoolMax,
                schoolUsed
        );
        jdbcTemplate.update(
                """
                INSERT INTO team_registration
                    (team_id, edition_id, round_no, status, members_snapshot,
                     quota_held, quota_school_id, track_id, track_name_snapshot,
                     track_quota_limited_snapshot, track_max_teams_snapshot,
                     track_quota_held, submitted_at, created_by, deleted, version)
                VALUES (?, ?, 1, 'PENDING_TEACHER',
                        CAST('[{"member_id":"1"}]' AS JSON),
                        0, ?, ?, ?, 1, ?, 0, NOW(), 1, 0, 0)
                """,
                uniqueId(),
                editionId,
                schoolId,
                trackId,
                "Quota Track " + suffix,
                trackMax
        );
        long registrationId = jdbcTemplate.queryForObject(
                "SELECT id FROM team_registration WHERE edition_id = ? ORDER BY id DESC LIMIT 1",
                Long.class,
                editionId
        );
        return new Fixture(
                editionId,
                trackId,
                schoolId,
                registrationId
        );
    }

    private int schoolUsed(long editionId, long schoolId) {
        return jdbcTemplate.queryForObject(
                "SELECT used_teams FROM edition_school_quota WHERE edition_id = ? AND school_id = ?",
                Integer.class,
                editionId,
                schoolId
        );
    }

    private int trackOccupied(long trackId) {
        return jdbcTemplate.queryForObject(
                "SELECT occupied_count FROM contest_track WHERE id = ?",
                Integer.class,
                trackId
        );
    }

    private int registrationQuotaHeld(long registrationId) {
        return jdbcTemplate.queryForObject(
                "SELECT quota_held FROM team_registration WHERE id = ?",
                Integer.class,
                registrationId
        );
    }

    private int registrationTrackHeld(long registrationId) {
        return jdbcTemplate.queryForObject(
                "SELECT track_quota_held FROM team_registration WHERE id = ?",
                Integer.class,
                registrationId
        );
    }

    private long uniqueId() {
        return 8_100_000_000_000_000L
                + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
    }

    private record Fixture(
            long editionId,
            long trackId,
            long schoolId,
            long registrationId
    ) {
        void cleanup(JdbcTemplate jdbcTemplate) {
            jdbcTemplate.update("DELETE FROM team_registration WHERE id = ?", registrationId);
            jdbcTemplate.update("DELETE FROM edition_school_quota WHERE edition_id = ?", editionId);
            jdbcTemplate.update("DELETE FROM contest_track WHERE id = ?", trackId);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.team.support.mapper")
    @Import(MybatisPlusConfig.class)
    static class TestApplication {
    }
}

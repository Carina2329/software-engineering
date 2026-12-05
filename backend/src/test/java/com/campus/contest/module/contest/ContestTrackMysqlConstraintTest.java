package com.campus.contest.module.contest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RUN_CONTEST_TRACK_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = ContestTrackMysqlConstraintTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${CONTEST_TRACK_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_track_migration?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${CONTEST_TRACK_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${CONTEST_TRACK_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
@Transactional
class ContestTrackMysqlConstraintTest {

    private static final long EDITION_ID = 90_000_001L;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void uniqueDefaultTrackPerEditionIsEnforcedByDatabase() {
        insertTrack(EDITION_ID, "默认赛道一", 1, 0);
        assertThat(countDefaultTracks(EDITION_ID)).isEqualTo(1);

        assertThatThrownBy(() -> insertTrack(EDITION_ID, "默认赛道二", 1, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(countDefaultTracks(EDITION_ID)).isEqualTo(1);
    }

    @Test
    void visibleTrackNameIsUniqueWithinEdition() {
        insertTrack(EDITION_ID, "赛道A", 0, 1);

        assertThatThrownBy(() -> insertTrack(EDITION_ID, "赛道A", 0, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void trackCapacityCannotBeExceeded() {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO contest_track (
                  edition_id, track_name, topic_mode, max_teams, occupied_count,
                  status, is_default, visible, created_by, deleted, version
                ) VALUES (?, ?, 'NO_TOPIC', 2, 3, 1, 0, 1, 0, 0, 0)
                """, EDITION_ID, "超卖赛道"))
                .hasMessageContaining("chk_track_capacity");
    }

    @Test
    void enabledTopicCodeIsUniquePerTrack() {
        long trackId = insertTrack(EDITION_ID, "赛道B", 0, 1);
        insertTopic(trackId, "T-001");
        assertThatThrownBy(() -> insertTopic(trackId, "T-001"))
                .isInstanceOf(DataIntegrityViolationException.class);
        insertTopic(trackId, "T-002");
    }

    @Test
    void defaultTrackMustStayEnabledAndHidden() {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO contest_track (
                  edition_id, track_name, topic_mode, max_teams, occupied_count,
                  status, is_default, visible, created_by, deleted, version
                ) VALUES (?, '停用默认赛道', 'NO_TOPIC', NULL, 0, 0, 1, 0, 0, 0, 0)
                """, EDITION_ID))
                .hasMessageContaining("chk_track_default_state");
    }

    @Test
    void topicCannotReferenceMissingTrack() {
        assertThatThrownBy(() -> insertTopic(Long.MAX_VALUE, "T-ORPHAN"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long insertTrack(
            long editionId,
            String name,
            int isDefault,
            int visible
    ) {
        jdbcTemplate.update("""
                INSERT INTO contest_track (
                  edition_id, track_name, topic_mode, max_teams, occupied_count,
                  status, is_default, visible, sort_order,
                  created_by, deleted, version
                ) VALUES (?, ?, 'NO_TOPIC', NULL, 0, 1, ?, ?, 0, 0, 0, 0)
                """, editionId, name, isDefault, visible);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM contest_track WHERE edition_id = ? AND track_name = ? ORDER BY id DESC LIMIT 1",
                Long.class,
                editionId,
                name
        );
    }

    private void insertTopic(long trackId, String code) {
        jdbcTemplate.update("""
                INSERT INTO contest_topic (
                  track_id, topic_name, topic_code, status, sort_order,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, 1, 0, 0, 0, 0)
                """, trackId, "赛题-" + code, code);
    }

    private int countDefaultTracks(long editionId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM contest_track WHERE edition_id = ? AND is_default = 1 AND deleted = 0",
                Integer.class,
                editionId
        );
        return count == null ? 0 : count;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

package com.campus.contest.module.work;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RUN_WORK_SUBMISSION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = WorkSubmissionMysqlConstraintTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${WORK_SUBMISSION_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_work_submission_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${WORK_SUBMISSION_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${WORK_SUBMISSION_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
@Transactional
class WorkSubmissionMysqlConstraintTest {

    private static final long REGISTRATION_ID = 9_100_001L;
    private static final long TEAM_ID = 9_200_001L;
    private static final long EDITION_ID = 9_300_001L;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void registrationAndVersionNoAreUnique() {
        insertSubmission(REGISTRATION_ID, 1, 0);

        assertThatThrownBy(() -> insertSubmission(REGISTRATION_ID, 1, 2))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void registrationHasAtMostOneDraftAndOneSubmitted() {
        insertSubmission(REGISTRATION_ID, 1, 0);
        assertThatThrownBy(() -> insertSubmission(REGISTRATION_ID, 2, 0))
                .isInstanceOf(DataIntegrityViolationException.class);

        insertSubmission(REGISTRATION_ID + 1, 1, 1);
        assertThatThrownBy(() -> insertSubmission(REGISTRATION_ID + 1, 2, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unknownSubmissionStatusIsRejected() {
        assertThatThrownBy(() -> insertSubmission(REGISTRATION_ID, 1, 3))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_work_submission_status");
    }

    @Test
    void materialPolicyRequiresFrozenModes() {
        jdbcTemplate.update("""
                INSERT INTO edition_work_policy (
                  edition_id, main_material_mode, code_archive_mode,
                  demo_video_mode, git_repo_mode, created_by, version
                ) VALUES (?, 'OPTIONAL', 'OPTIONAL', 'OPTIONAL', 'OPTIONAL', 0, 0)
                """, EDITION_ID);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO edition_work_policy (
                  edition_id, main_material_mode, code_archive_mode,
                  demo_video_mode, git_repo_mode, created_by, version
                ) VALUES (?, 'UNKNOWN', 'OPTIONAL', 'OPTIONAL', 'OPTIONAL', 0, 0)
                """, EDITION_ID + 1))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_work_policy_main_mode");
    }

    @Test
    void presetTopicLockIsUniquePerRegistration() {
        insertContentLock(REGISTRATION_ID);

        assertThatThrownBy(() -> insertContentLock(REGISTRATION_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void workFileTypeIsUniquePerSubmission() {
        long submissionId = insertSubmission(REGISTRATION_ID, 1, 0);
        insertWorkFile(submissionId, 1);

        assertThatThrownBy(() -> insertWorkFile(submissionId, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertWorkFile(submissionId, 3))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_work_file_type");
    }

    private long insertSubmission(long registrationId, int versionNo, int status) {
        jdbcTemplate.update("""
                INSERT INTO work_submission (
                  team_id, edition_id, registration_id, version_no, status,
                  work_title, created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, '测试作品', 0, 0, 0)
                """, TEAM_ID, EDITION_ID, registrationId, versionNo, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM work_submission WHERE registration_id = ? AND version_no = ?",
                Long.class,
                registrationId,
                versionNo
        );
    }

    private void insertContentLock(long registrationId) {
        jdbcTemplate.update("""
                INSERT INTO work_content_lock (
                  registration_id, track_id_snapshot, locked_topic_id,
                  locked_topic_code_snapshot, locked_topic_name_snapshot, locked_at
                ) VALUES (?, 1, 1, 'T-001', '固定赛题', NOW())
                """, registrationId);
    }

    private void insertWorkFile(long submissionId, int fileType) {
        jdbcTemplate.update("""
                INSERT INTO work_file (
                  submission_id, file_id, file_type, sort_no, created_by, version
                ) VALUES (?, ?, ?, 0, 0, 0)
                """, submissionId, submissionId + fileType, fileType);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

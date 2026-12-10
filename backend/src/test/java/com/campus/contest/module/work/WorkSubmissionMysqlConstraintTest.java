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
    void dynamicMaterialRequiresSupportedTypeAndMode() {
        long configId = insertWorkConfig(EDITION_ID);
        jdbcTemplate.update("""
                INSERT INTO edition_work_material (
                  config_id, material_name, material_type, material_mode,
                  visibility, sort_no, allowed_extensions,
                  max_file_size_bytes, created_by, deleted, version
                ) VALUES (?, '主文件', 'FILE', 'OPTIONAL', 'BLIND_REVIEW',
                          1, 'pdf', 1048576, 0, 0, 0)
                """, configId);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO edition_work_material (
                  config_id, material_name, material_type, material_mode,
                  visibility, sort_no, allowed_extensions, max_file_size_bytes,
                  created_by, deleted, version
                ) VALUES (?, '非法模式', 'FILE', 'UNKNOWN', 'BLIND_REVIEW',
                          2, 'pdf', 1048576, 0, 0, 0)
                """, configId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_edition_work_material_mode");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO edition_work_material (
                  config_id, material_name, material_type, material_mode,
                  visibility, sort_no, created_by, deleted, version
                ) VALUES (?, '非法类型', 'UNKNOWN', 'OPTIONAL', 'BLIND_REVIEW',
                          3, 0, 0, 0)
                """, configId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void presetTopicLockIsUniquePerRegistration() {
        insertContentLock(REGISTRATION_ID);

        assertThatThrownBy(() -> insertContentLock(REGISTRATION_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void dynamicMaterialFileMappingAllowsMultipleFilesButRejectsDuplicates() {
        long submissionId = insertSubmission(REGISTRATION_ID, 1, 0);
        long configId = insertWorkConfig(EDITION_ID);
        long materialId = insertWorkMaterial(configId);
        long snapshotId = insertSubmissionMaterial(submissionId, materialId);

        insertWorkFile(snapshotId, submissionId + 1);
        insertWorkFile(snapshotId, submissionId + 2);

        assertThatThrownBy(() -> insertWorkFile(snapshotId, submissionId + 1))
                .isInstanceOf(DataIntegrityViolationException.class);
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

    private long insertWorkConfig(long editionId) {
        jdbcTemplate.update("""
                INSERT INTO edition_work_config (
                  edition_id, material_version, rubric_version,
                  created_by, updated_by
                ) VALUES (?, 1, 0, 0, 0)
                """, editionId);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM edition_work_config WHERE edition_id = ?",
                Long.class,
                editionId
        );
    }

    private long insertWorkMaterial(long configId) {
        jdbcTemplate.update("""
                INSERT INTO edition_work_material (
                  config_id, material_name, material_type, material_mode,
                  visibility, sort_no, allowed_extensions,
                  max_file_size_bytes, created_by, deleted, version
                ) VALUES (?, '测试文件', 'FILE', 'REQUIRED', 'BLIND_REVIEW',
                          1, 'pdf', 1048576, 0, 0, 0)
                """, configId);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM edition_work_material WHERE config_id = ?",
                Long.class,
                configId
        );
    }

    private long insertSubmissionMaterial(long submissionId, long materialId) {
        jdbcTemplate.update("""
                INSERT INTO work_submission_material (
                  submission_id, edition_material_id, material_name_snapshot,
                  material_type_snapshot, material_mode_snapshot,
                  visibility_snapshot, sort_no_snapshot,
                  created_by, deleted, version
                ) VALUES (?, ?, '测试文件', 'FILE', 'REQUIRED',
                          'BLIND_REVIEW', 1, 0, 0, 0)
                """, submissionId, materialId);
        return jdbcTemplate.queryForObject("""
                SELECT id FROM work_submission_material
                 WHERE submission_id = ? AND edition_material_id = ?
                """, Long.class, submissionId, materialId);
    }

    private void insertWorkFile(long submissionMaterialId, long fileId) {
        jdbcTemplate.update("""
                INSERT INTO work_file (
                  submission_material_id, file_id, sort_no, created_by, version
                ) VALUES (?, ?, 0, 0, 0)
                """, submissionMaterialId, fileId);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

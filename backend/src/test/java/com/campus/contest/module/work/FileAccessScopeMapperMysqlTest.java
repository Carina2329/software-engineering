package com.campus.contest.module.work;

import com.campus.contest.module.work.mapper.FileAccessScopeMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "RUN_WORK_SUBMISSION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = FileAccessScopeMapperMysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${WORK_SUBMISSION_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_work_submission_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${WORK_SUBMISSION_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${WORK_SUBMISSION_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
@Transactional
class FileAccessScopeMapperMysqlTest {

    private static final long EDITION_ID = 9_400_001L;
    private static final long TEAM_ID = 9_410_001L;
    private static final long LEADER_ID = 9_420_001L;
    private static final long TEACHER_ID = 9_420_002L;
    private static final long FILE_ID = 9_430_001L;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FileAccessScopeMapper mapper;

    @Test
    void dynamicAttachmentResolvesLeaderTeacherAdminAndDraftIsolation() {
        jdbcTemplate.update("""
                INSERT INTO team (
                  id, edition_id, team_name, team_code, leader_id, teacher_id,
                  created_by, deleted, version
                ) VALUES (?, ?, '权限测试队', 'SCOPE-A', ?, ?,
                          0, 0, 0)
                """, TEAM_ID, EDITION_ID, LEADER_ID, TEACHER_ID);
        jdbcTemplate.update("""
                INSERT INTO team_member (
                  team_id, user_id, edition_id, member_name,
                  school_id, student_no, is_leader, status,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, '权限队长', 1, 'SCOPE-LEADER', 1, 1, 0, 0, 0)
                """, TEAM_ID, LEADER_ID, EDITION_ID);

        long submittedId = insertSubmission(9_440_001L, 1);
        long submittedSnapshot = insertSnapshot(submittedId);
        insertDynamicFile(submittedSnapshot, FILE_ID);

        assertThat(mapper.countFormalReferences(FILE_ID)).isEqualTo(1);
        assertThat(mapper.selectFormalEditionIds(FILE_ID)).containsExactly(EDITION_ID);
        assertThat(mapper.countTeamAccess(FILE_ID, LEADER_ID)).isEqualTo(1);
        assertThat(mapper.countGuidedAccess(FILE_ID, TEACHER_ID)).isEqualTo(1);
        assertThat(mapper.countGuidedAccess(FILE_ID, 9_420_003L)).isZero();

        long draftId = insertSubmission(9_440_002L, 0);
        long draftSnapshot = insertSnapshot(draftId);
        long draftFileId = FILE_ID + 1;
        insertDynamicFile(draftSnapshot, draftFileId);

        assertThat(mapper.countDraftReferences(draftFileId)).isEqualTo(1);
        assertThat(mapper.countFormalReferences(draftFileId)).isZero();
        assertThat(mapper.countGuidedAccess(draftFileId, TEACHER_ID)).isZero();
        assertThat(mapper.selectFormalEditionIds(draftFileId)).isEmpty();
    }

    private long insertSubmission(long registrationId, int status) {
        jdbcTemplate.update("""
                INSERT INTO work_submission (
                  team_id, edition_id, registration_id, version_no, status,
                  work_title, created_by, deleted, version
                ) VALUES (?, ?, ?, 1, ?, '权限链作品', 0, 0, 0)
                """, TEAM_ID, EDITION_ID, registrationId, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM work_submission WHERE registration_id = ?",
                Long.class,
                registrationId
        );
    }

    private long insertSnapshot(long submissionId) {
        long configId = insertConfig(submissionId);
        long materialId = insertMaterial(configId);
        jdbcTemplate.update("""
                INSERT INTO work_submission_material (
                  submission_id, edition_material_id, material_name_snapshot,
                  material_type_snapshot, material_mode_snapshot,
                  visibility_snapshot, sort_no_snapshot,
                  created_by, deleted, version
                ) VALUES (?, ?, '权限文件', 'FILE', 'REQUIRED',
                          'BLIND_REVIEW', 1, 0, 0, 0)
                """, submissionId, materialId);
        return jdbcTemplate.queryForObject("""
                SELECT id FROM work_submission_material
                 WHERE submission_id = ? AND edition_material_id = ?
                """, Long.class, submissionId, materialId);
    }

    private long insertConfig(long submissionId) {
        jdbcTemplate.update("""
                INSERT INTO edition_work_config (
                  edition_id, material_version, rubric_version,
                  created_by, updated_by
                ) VALUES (?, ?, 0, 0, 0)
                ON DUPLICATE KEY UPDATE edition_id = edition_id
                """, EDITION_ID + submissionId, submissionId);
        return jdbcTemplate.queryForObject("""
                SELECT id FROM edition_work_config WHERE edition_id = ?
                """, Long.class, EDITION_ID + submissionId);
    }

    private long insertMaterial(long configId) {
        jdbcTemplate.update("""
                INSERT INTO edition_work_material (
                  config_id, material_name, material_type, material_mode,
                  visibility, sort_no, allowed_extensions,
                  max_file_size_bytes, created_by, deleted, version
                ) VALUES (?, CONCAT('权限文件-', ?), 'FILE', 'REQUIRED',
                          'BLIND_REVIEW', 1, 'pdf', 1048576, 0, 0, 0)
                """, configId, configId);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM edition_work_material WHERE config_id = ?",
                Long.class,
                configId
        );
    }

    private void insertDynamicFile(long snapshotId, long fileId) {
        jdbcTemplate.update("""
                INSERT INTO work_file (
                  submission_material_id, file_id, sort_no, created_by, version
                ) VALUES (?, ?, 0, 0, 0)
                """, snapshotId, fileId);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

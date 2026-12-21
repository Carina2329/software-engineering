package com.campus.contest.module.review;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RUN_WORK_SUBMISSION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = ReviewStage3MysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${WORK_SUBMISSION_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_work_submission_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${WORK_SUBMISSION_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${WORK_SUBMISSION_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
@Transactional
class ReviewStage3MysqlTest {
    private static final long EDITION_ID = 9_500_001L;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void rubricCanBeRecreatedAfterSoftDeleteAndRejectsInvalidRange() {
        long first = insertRubric("论文质量", "0-100", 1, 60);
        jdbc.update("UPDATE review_rubric SET deleted=1, deleted_at=NOW() WHERE id=?", first);
        long second = insertRubric("论文质量", "0-100", 1, 60);
        assertThat(second).isNotEqualTo(first);

        assertThatThrownBy(() -> insertRubric("非法范围", "1-100", 2, 60))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertRubric("非法权重", "0-100", 3, 0))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void reviewAssignmentHistoryIsUniqueAndCancellationKeepsReason() {
        long first = insertAssignment(9_510_001L, 9_520_001L);
        assertThatThrownBy(() -> insertAssignment(9_510_001L, 9_520_001L))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("""
                UPDATE review_assignment
                   SET status=4, cancel_reason='重复分配', cancelled_at=NOW(),
                       cancelled_by=7, version=version+1
                 WHERE id=?
                """, first);
        assertThat(jdbc.queryForObject(
                "SELECT cancel_reason FROM review_assignment WHERE id=?",
                String.class, first)).isEqualTo("重复分配");
    }

    private long insertRubric(String name, String range, int sort, double weight) {
        jdbc.update("""
                INSERT INTO review_rubric (
                  edition_id, dimension_name, weight, score_range, sort_no,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, 0, 0, 0)
                """, EDITION_ID, name, weight, range, sort);
        return jdbc.queryForObject("""
                SELECT id FROM review_rubric
                 WHERE edition_id=? AND dimension_name=? AND deleted=0
                """, Long.class, EDITION_ID, name);
    }

    private long insertAssignment(long submissionId, long reviewerId) {
        jdbc.update("""
                INSERT INTO review_assignment (
                  edition_id, submission_id, reviewer_id, status,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, 1, 0, 0, 0)
                """, EDITION_ID, submissionId, reviewerId);
        return jdbc.queryForObject("""
                SELECT id FROM review_assignment
                 WHERE submission_id=? AND reviewer_id=?
                """, Long.class, submissionId, reviewerId);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {}
}

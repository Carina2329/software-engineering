package com.campus.contest.module.recommendation;

import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.support.EmailFieldTestSupport;
import com.campus.contest.module.recommendation.dto.RecommendationCandidateRow;
import com.campus.contest.module.recommendation.mapper.RecommendationCandidateMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 MySQL 验证推荐候选 SQL 的初步资格筛选、排序和条数上限。
 * 使用独立分类值和事务回滚，避免影响已有数据。
 */
@EnabledIfEnvironmentVariable(named = "RUN_RECOMMENDATION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = RecommendationCandidateMysqlTest.TestApplication.class,
        properties = "spring.main.web-application-type=none"
)
@Transactional
class RecommendationCandidateMysqlTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2076, 12, 1, 12, 0);

    @Autowired
    private RecommendationCandidateMapper candidateMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void returnsOnlyRegisteringVisibleCandidatesOrderedAndLimited() {
        String category = "REC_TEST_" + suffix();
        long schoolId = requiredSchool();
        long contestA = insertContest(category);
        long contestB = insertContest(category);
        long contestC = insertContest(category);
        long contestD = insertContest(category);
        long contestE = insertContest(category);
        long contestF = insertContest(category);
        long otherCategoryContest = insertContest("REC_OTHER_" + suffix());

        long editionA = insertEdition(contestA, schoolId, "A", "NATIONAL", "PUBLIC", null, null,
                1, NOW.plusDays(2), "OPEN");
        long editionB = insertEdition(contestB, schoolId, "B", "NATIONAL", "PUBLIC", null, null,
                1, NOW.plusDays(1), "OPEN");
        long editionC = insertEdition(contestC, schoolId, "C", "NATIONAL", "PUBLIC", null, null,
                1, NOW.plusDays(1), "OPEN");
        insertEdition(contestD, schoolId, "D", "NATIONAL", "PUBLIC", null, null,
                1, NOW.plusDays(3), "OPEN");
        insertEdition(contestE, schoolId, "E", "NATIONAL", "PUBLIC", null, null,
                0, NOW.plusDays(1), "OPEN");
        insertEdition(contestF, schoolId, "F", "NATIONAL", "PUBLIC", null, null,
                1, NOW.minusDays(1), "OPEN");
        insertEdition(otherCategoryContest, schoolId, "G", "NATIONAL", "PUBLIC", null, null,
                1, NOW.plusDays(1), "OPEN");

        List<RecommendationCandidateRow> rows = candidates(
                category, null, schoolId, "510000", List.of(), 100L, null);

        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .containsExactly(editionB, editionC, editionA);
    }

    @Test
    void excludesLastViewedContestAndRequiresGrantForInvitedEdition() {
        String category = "REC_TEST_" + suffix();
        long schoolId = requiredSchool();
        long viewedContest = insertContest(category);
        long invitedContest = insertContest(category);
        long uninvitedContest = insertContest(category);
        long viewedEdition = insertEdition(viewedContest, schoolId, "VIEWED", "NATIONAL", "PUBLIC",
                null, null, 1, NOW.plusDays(1), "OPEN");
        long invitedEdition = insertEdition(invitedContest, schoolId, "INVITED", "NATIONAL", "PUBLIC",
                null, null, 1, NOW.plusDays(2), "INVITED");
        long uninvitedEdition = insertEdition(uninvitedContest, schoolId, "UNINVITED", "NATIONAL",
                "PUBLIC", null, null, 1, NOW.plusDays(3), "INVITED");
        long userId = insertUser(schoolId);
        insertGrant(invitedEdition, userId, schoolId);

        List<RecommendationCandidateRow> rows = candidates(
                category, viewedContest, schoolId, "510000", List.of(), userId, "S001");

        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .containsExactly(invitedEdition);
        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .doesNotContain(viewedEdition, uninvitedEdition);
    }

    @Test
    void excludesEditionWithExistingLiveRegistration() {
        String category = "REC_TEST_" + suffix();
        long schoolId = requiredSchool();
        long contestId = insertContest(category);
        long editionId = insertEdition(contestId, schoolId, "REGISTERED", "NATIONAL", "PUBLIC",
                null, null, 1, NOW.plusDays(1), "OPEN");
        long otherContest = insertContest(category);
        long otherEdition = insertEdition(otherContest, schoolId, "FREE", "NATIONAL", "PUBLIC",
                null, null, 1, NOW.plusDays(2), "OPEN");
        long userId = insertUser(schoolId);
        insertRegistration(editionId, userId, schoolId);

        List<RecommendationCandidateRow> rows = candidates(
                category, null, schoolId, "510000", List.of(), userId, "S001");

        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .containsExactly(otherEdition)
                .doesNotContain(editionId);
    }

    @Test
    void appliesVisibilityScopeAndHidesDraft() {
        String category = "REC_TEST_" + suffix();
        long schoolId = requiredSchool();
        long otherSchoolId = insertOtherSchool();
        long contestId = insertContest(category);

        long sameSchoolEdition = insertEdition(contestId, schoolId, "SAME_SCHOOL", "SCHOOL",
                "SCHOOL", schoolId, null, 1, NOW.plusDays(1), "OPEN");
        long otherSchoolEdition = insertEdition(contestId, schoolId, "OTHER_SCHOOL", "SCHOOL",
                "SCHOOL", otherSchoolId, null, 1, NOW.plusDays(1), "OPEN");
        long sameProvinceEdition = insertEdition(contestId, schoolId, "SAME_PROVINCE", "PROVINCE",
                "PROVINCE", null, "510000", 1, NOW.plusDays(2), "OPEN");
        long otherProvinceEdition = insertEdition(contestId, schoolId, "OTHER_PROVINCE", "PROVINCE",
                "PROVINCE", null, "430000", 1, NOW.plusDays(2), "OPEN");
        long unlistedEdition = insertEdition(contestId, schoolId, "UNLISTED_SCOPED", "NATIONAL",
                "UNLISTED", null, null, 1, NOW.plusDays(3), "OPEN");
        long unlistedWithoutScope = insertEdition(contestId, schoolId, "UNLISTED_FREE", "NATIONAL",
                "UNLISTED", null, null, 1, NOW.plusDays(3), "OPEN");
        long draftEdition = insertEdition(contestId, schoolId, "DRAFT", "NATIONAL", "PUBLIC",
                null, null, 0, NOW.plusDays(1), "OPEN");
        long publicEdition = insertEdition(contestId, schoolId, "PUBLIC", "NATIONAL", "PUBLIC",
                null, null, 1, NOW.plusDays(4), "OPEN");

        List<RecommendationCandidateRow> rows = candidates(
                category, null, schoolId, "510000", List.of(unlistedEdition), 100L, null);

        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .containsExactly(sameSchoolEdition, sameProvinceEdition, unlistedEdition);
        assertThat(rows).extracting(RecommendationCandidateRow::editionId)
                .doesNotContain(otherSchoolEdition, otherProvinceEdition, unlistedWithoutScope,
                        draftEdition, publicEdition);
    }

    @Test
    void hidesUnlistedEditionWithoutEventScope() {
        String category = "REC_TEST_" + suffix();
        long schoolId = requiredSchool();
        long contestId = insertContest(category);
        long unlistedEdition = insertEdition(contestId, schoolId, "UNLISTED_ONLY", "NATIONAL",
                "UNLISTED", null, null, 1, NOW.plusDays(1), "OPEN");

        assertThat(candidates(category, null, schoolId, "510000", List.of(), 100L, null))
                .extracting(RecommendationCandidateRow::editionId)
                .doesNotContain(unlistedEdition);
        assertThat(candidates(category, null, schoolId, "510000", List.of(unlistedEdition), 100L, null))
                .extracting(RecommendationCandidateRow::editionId)
                .containsExactly(unlistedEdition);
    }

    private List<RecommendationCandidateRow> candidates(
            String category,
            Long excludedContestId,
            Long schoolId,
            String provinceCode,
            List<Long> eventIds,
            Long userId,
            String studentNo
    ) {
        return candidateMapper.selectCandidates(
                category,
                excludedContestId,
                NOW,
                3,
                schoolId,
                provinceCode,
                eventIds,
                userId,
                studentNo
        );
    }

    private long requiredSchool() {
        Long schoolId = jdbcTemplate.queryForObject(
                "SELECT id FROM organization WHERE org_type = 'SCHOOL' AND deleted = 0 ORDER BY id LIMIT 1",
                Long.class
        );
        assertThat(schoolId).as("organization SCHOOL prerequisite").isNotNull();
        return schoolId;
    }

    private long insertOtherSchool() {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        String suffix = suffix();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO organization
                        (org_code, org_name, org_type, province_code, status, created_by, deleted, version)
                    VALUES (?, ?, 'SCHOOL', '430000', 1, 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setString(1, "REC_ORG_" + suffix);
            statement.setString(2, "推荐测试他校" + suffix);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertContest(String category) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO contest
                        (contest_name, series_code, level, category, organizer, created_by, deleted, version)
                    VALUES (?, ?, 'NATIONAL', ?, '测试主办方', 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            String suffix = suffix();
            statement.setString(1, "推荐测试竞赛" + suffix);
            statement.setString(2, "REC_" + suffix);
            statement.setString(3, category);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertEdition(
            long contestId,
            long ownerOrgId,
            String name,
            String level,
            String visibility,
            Long schoolId,
            String provinceCode,
            int status,
            LocalDateTime deadline,
            String entryMode
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO contest_edition
                        (contest_id, owner_org_id, edition_name, year, level, school_id, province_code,
                         status, register_deadline, visibility, entry_mode, created_by, deleted, version)
                    VALUES (?, ?, ?, 2076, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setLong(1, contestId);
            statement.setLong(2, ownerOrgId);
            statement.setString(3, name + "-" + suffix());
            statement.setString(4, level);
            if (schoolId == null) {
                statement.setNull(5, java.sql.Types.BIGINT);
            } else {
                statement.setLong(5, schoolId);
            }
            statement.setString(6, provinceCode);
            statement.setInt(7, status);
            statement.setObject(8, deadline);
            statement.setString(9, visibility);
            statement.setString(10, entryMode);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertUser(long schoolId) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        String username = "rec_" + suffix();
        String email = username + "@example.edu";
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO sys_user
                        (username, real_name, password_hash, email, email_hash, student_no, school_id,
                         school_verification_status, status, created_by, deleted, version)
                    VALUES (?, '推荐测试学生', 'x', ?, ?, 'S001', ?, 'VERIFIED', 1, 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setString(1, username);
            statement.setString(2, EmailFieldTestSupport.encryptedEmail(email));
            statement.setString(3, EmailFieldTestSupport.emailHash(email));
            statement.setLong(4, schoolId);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private void insertGrant(long editionId, long userId, long schoolId) {
        jdbcTemplate.update(
                """
                INSERT INTO edition_entry_grant
                    (target_edition_id, grant_type, leader_user_id, leader_name, school_id, student_no,
                     status, created_by, deleted, version)
                VALUES (?, 'INVITED', ?, '推荐测试学生', ?, 'S001', 'ACTIVE', 0, 0, 0)
                """,
                editionId,
                userId,
                schoolId
        );
    }

    private void insertRegistration(long editionId, long userId, long schoolId) {
        KeyHolder teamKey = new GeneratedKeyHolder();
        String suffix = suffix();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO team
                        (edition_id, team_name, team_code, leader_id, status, member_count,
                         created_by, deleted, version)
                    VALUES (?, ?, ?, ?, 1, 1, ?, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setLong(1, editionId);
            statement.setString(2, "推荐测试队伍" + suffix);
            statement.setString(3, "T" + suffix);
            statement.setLong(4, userId);
            statement.setLong(5, userId);
            return statement;
        }, teamKey);
        long teamId = teamKey.getKey().longValue();

        jdbcTemplate.update(
                """
                INSERT INTO team_member
                    (team_id, edition_id, user_id, member_name, school_id, student_no,
                     is_leader, status, created_by, deleted)
                VALUES (?, ?, ?, '推荐测试学生', ?, 'S001', 1, 1, ?, 0)
                """,
                teamId,
                editionId,
                userId,
                schoolId,
                userId
        );
        jdbcTemplate.update(
                """
                INSERT INTO team_registration
                    (team_id, edition_id, round_no, status, members_snapshot, submitted_at,
                     created_by, deleted, version)
                VALUES (?, ?, 1, 'APPROVED', ?, ?, ?, 0, 0)
                """,
                teamId,
                editionId,
                "[{\"name\":\"推荐测试学生\",\"student_no\":\"S001\"}]",
                NOW.minusHours(1),
                userId
        );
    }

    private String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.recommendation.mapper")
    @Import(MybatisPlusConfig.class)
    static class TestApplication {
    }
}

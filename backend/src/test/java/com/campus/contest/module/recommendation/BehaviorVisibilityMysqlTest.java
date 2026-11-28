package com.campus.contest.module.recommendation;

import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.module.contest.entity.ContestDO;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestAccessMapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-100 复用竞赛可见性条件的真实 MySQL 验证：
 * 已发布可见、草稿不可见、未授权 UNLISTED 不可见、他校不可见。
 */
@EnabledIfEnvironmentVariable(named = "RUN_RECOMMENDATION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = BehaviorVisibilityMysqlTest.TestApplication.class,
        properties = "spring.main.web-application-type=none"
)
@Transactional
class BehaviorVisibilityMysqlTest {

    @Autowired
    private ContestAccessMapper contestAccessMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void publishedEditionIsVisibleAndDraftOnlyContestIsHidden() {
        long schoolId = requiredSchool();
        long publishedContest = insertContest();
        insertEdition(publishedContest, schoolId, "PUBLISHED", 1, "PUBLIC", null, null);
        long draftContest = insertContest();
        insertEdition(draftContest, schoolId, "DRAFT_ONLY", 0, "PUBLIC", null, null);

        assertThat(visibleContestId(publishedContest, schoolId, 510000L, List.of()))
                .isEqualTo(publishedContest);
        assertThat(visibleContestId(draftContest, schoolId, 510000L, List.of()))
                .isNull();
    }

    @Test
    void schoolProvinceAndUnlistedVisibilityMatchAccessCriteria() {
        long schoolId = requiredSchool();
        long otherSchoolId = insertOtherSchool();

        long schoolContest = insertContest();
        insertEdition(schoolContest, schoolId, "SCHOOL_MINE", 1, "SCHOOL", schoolId, null);
        long otherSchoolContest = insertContest();
        insertEdition(otherSchoolContest, schoolId, "SCHOOL_OTHER", 1, "SCHOOL", otherSchoolId, null);

        long provinceContest = insertContest();
        long provinceEditionId = insertEdition(provinceContest, schoolId, "PROVINCE_MINE", 1,
                "PROVINCE", null, "510000");
        long otherProvinceContest = insertContest();
        insertEdition(otherProvinceContest, schoolId, "PROVINCE_OTHER", 1,
                "PROVINCE", null, "430000");

        long unlistedContest = insertContest();
        long unlistedEditionId = insertEdition(unlistedContest, schoolId, "UNLISTED_SCOPED", 1,
                "UNLISTED", null, null);
        long unlistedWithoutScope = insertContest();
        insertEdition(unlistedWithoutScope, schoolId, "UNLISTED_FREE", 1, "UNLISTED", null, null);

        assertThat(visibleContestId(schoolContest, schoolId, 510000L, List.of()))
                .isEqualTo(schoolContest);
        assertThat(visibleContestId(otherSchoolContest, schoolId, 510000L, List.of()))
                .isNull();
        assertThat(visibleContestId(provinceContest, schoolId, 510000L, List.of()))
                .isEqualTo(provinceContest);
        assertThat(visibleContestId(otherProvinceContest, schoolId, 510000L, List.of()))
                .isNull();
        assertThat(visibleContestId(unlistedContest, schoolId, 510000L, List.of()))
                .isNull();
        assertThat(visibleContestId(unlistedContest, schoolId, 510000L, List.of(unlistedEditionId)))
                .isEqualTo(unlistedContest);
        assertThat(provinceEditionId).isPositive();
    }

    private Long visibleContestId(
            Long contestId,
            Long schoolId,
            Long provinceCode,
            List<Long> eventIds
    ) {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setContestId(contestId);
        criteria.setViewerSchoolId(schoolId);
        criteria.setViewerProvinceCode(provinceCode);
        criteria.setEventIds(new ArrayList<>(eventIds));
        ContestDO contest = contestAccessMapper.selectContestById(criteria);
        return contest == null ? null : contest.getId();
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
            statement.setString(1, "REC_VIS_ORG_" + suffix);
            statement.setString(2, "可见性测试他校" + suffix);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertContest() {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        String suffix = suffix();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO contest
                        (contest_name, series_code, level, category, organizer, created_by, deleted, version)
                    VALUES (?, ?, 'NATIONAL', 'PROGRAMMING', '可见性测试主办方', 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setString(1, "可见性测试竞赛" + suffix);
            statement.setString(2, "VIS_" + suffix);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertEdition(
            long contestId,
            long ownerOrgId,
            String name,
            int status,
            String visibility,
            Long schoolId,
            String provinceCode
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        String suffix = suffix();
        String level = schoolId != null ? "SCHOOL" : provinceCode != null ? "PROVINCE" : "NATIONAL";
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO contest_edition
                        (contest_id, owner_org_id, edition_name, year, level, school_id, province_code,
                         status, register_deadline, visibility, entry_mode, created_by, deleted, version)
                    VALUES (?, ?, ?, 2076, ?, ?, ?, ?, ?, ?, 'OPEN', 0, 0, 0)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            statement.setLong(1, contestId);
            statement.setLong(2, ownerOrgId);
            statement.setString(3, name + "-" + suffix);
            statement.setString(4, level);
            if (schoolId == null) {
                statement.setNull(5, java.sql.Types.BIGINT);
            } else {
                statement.setLong(5, schoolId);
            }
            statement.setString(6, provinceCode);
            statement.setInt(7, status);
            statement.setObject(8, LocalDateTime.of(2076, 12, 31, 23, 59, 59));
            statement.setString(9, visibility);
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.contest.mapper")
    @Import(MybatisPlusConfig.class)
    static class TestApplication {
    }
}

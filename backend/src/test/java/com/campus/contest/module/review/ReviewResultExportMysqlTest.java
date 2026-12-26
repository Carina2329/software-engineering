package com.campus.contest.module.review;

import com.campus.contest.common.BizException;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.config.SysUserEmailMybatisConfig;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.controller.ReviewRankingController;
import com.campus.contest.module.review.mapper.ReviewRankingMapper;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingExcelService;
import com.campus.contest.module.review.service.impl.ReviewRankingServiceImpl;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.system.service.impl.AuditLogServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.support.EmailFieldTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@EnabledIfEnvironmentVariable(named = "RUN_WORK_SUBMISSION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = ReviewResultExportMysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${WORK_SUBMISSION_TEST_DB_URL:jdbc:mysql://127.0.0.1:3306/contest_work_submission_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${WORK_SUBMISSION_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${WORK_SUBMISSION_TEST_DB_PASSWORD:}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
class ReviewResultExportMysqlTest {

    private static final long ORG_A = 9_700_101L;
    private static final long ORG_B = 9_700_102L;
    private static final long CONTEST = 9_700_201L;
    private static final long EDITION = 9_700_301L;
    private static final long EMPTY_EDITION = 9_700_302L;
    private static final long TEST_USER = 9_700_901L;
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-16T02:00:00Z");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW =
            LocalDateTime.ofInstant(FIXED_INSTANT, BUSINESS_ZONE);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ReviewRankingMapper rankingMapper;
    @Autowired private ContestEditionMapper editionMapper;
    @Autowired private SysOperLogMapper operLogMapper;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final ReviewRankingExcelService excelService = new ReviewRankingExcelService();
    private ContestAuditService auditService;
    private ReviewRankingServiceImpl service;
    private long nextAssignmentId;

    @BeforeEach
    void setUp() {
        cleanup();
        nextAssignmentId = 9_705_000L;
        AuditLogService auditLogService =
                new AuditLogServiceImpl(
                        operLogMapper,
                        new LogSanitizer(objectMapper),
                        Clock.systemUTC()
                );
        auditService = new ContestAuditService(auditLogService, objectMapper);
        service = service(auditService);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    @DisplayName("真实 MySQL：当前报名/作品筛选、2～3 名确认、取消隔离、排序、禁用学校与同事务审计")
    void filtersCurrentCompletedSubmissionsAndAuditsSuccessfulExport() throws Exception {
        seedBase(true);
        seedSchool(ORG_B, "REX_B", "停用学校仍可归档", 0);
        String membersA = members(true, ORG_A, "张三", "李四");
        String membersB = members(true, ORG_B, "赵六");

        // 排名 1：2 名有效已确认，另 1 条 CANCELLED 的异常总分不参与且不阻断。
        seedTeam(9_701_001L, "高分归档队", membersB);
        long highReg = 9_702_001L;
        long highSubmission = 9_703_001L;
        seedRegistration(highReg, 9_701_001L, 1, "APPROVED", membersB);
        setCurrentRegistration(9_701_001L, highReg);
        insertSubmission(highSubmission, 9_701_001L, highReg, 1, 1, NOW.minusHours(1));
        addAssignment(highSubmission, 3, "100.00");
        addAssignment(highSubmission, 3, "100.00");
        addAssignment(highSubmission, 4, "150.00");

        // 排名 2：90.005 HALF_UP 为 90.01，与排名 3 同分同时间，按作品 ID 升序。
        seedTeam(9_701_002L, "同分小队", membersA);
        long sameSmallReg = 9_702_002L;
        seedRegistration(sameSmallReg, 9_701_002L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_002L, sameSmallReg);
        insertSubmission(9_703_002L, 9_701_002L, sameSmallReg, 1, 1, NOW.minusHours(2));
        addAssignment(9_703_002L, 3, "90.00");
        addAssignment(9_703_002L, 3, "90.01");

        // 排名 3：与上一队显示分、提交时间相同，作品 ID 更大。
        seedTeam(9_701_003L, "同分大队", membersA);
        long sameLargeReg = 9_702_003L;
        seedRegistration(sameLargeReg, 9_701_003L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_003L, sameLargeReg);
        insertSubmission(9_703_003L, 9_701_003L, sameLargeReg, 1, 1, NOW.minusHours(2));
        addAssignment(9_703_003L, 3, "90.01");
        addAssignment(9_703_003L, 3, "90.01");

        // 排名 4：作品 ID 最小但提交更晚，仍排在两个同分队之后。
        seedTeam(9_701_004L, "晚提交队", membersA);
        long laterReg = 9_702_004L;
        seedRegistration(laterReg, 9_701_004L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_004L, laterReg);
        insertSubmission(9_702_999L, 9_701_004L, laterReg, 1, 1, NOW.minusHours(1));
        addAssignment(9_702_999L, 3, "90.00");
        addAssignment(9_702_999L, 3, "90.02");

        // 排名 5：同一报名存在旧撤回版本和当前正式版本，只输出当前版本一次。
        seedTeam(9_701_007L, "旧版本队", membersA);
        long versionReg = 9_702_007L;
        seedRegistration(versionReg, 9_701_007L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_007L, versionReg);
        insertSubmission(9_703_007L, 9_701_007L, versionReg, 1, 2, NOW.minusHours(5));
        addAssignment(9_703_007L, 3, "100.00");
        addAssignment(9_703_007L, 3, "100.00");
        insertSubmission(9_703_008L, 9_701_007L, versionReg, 2, 1, NOW.minusHours(3));
        addAssignment(9_703_008L, 3, "80.00");
        addAssignment(9_703_008L, 3, "80.00");

        // 以下记录均不得进入排名。
        seedTeam(9_701_005L, "拒绝报名队", membersA);
        long rejectedReg = 9_702_005L;
        seedRegistration(rejectedReg, 9_701_005L, 1, "REJECTED", membersA);
        setCurrentRegistration(9_701_005L, rejectedReg);
        insertSubmission(9_703_005L, 9_701_005L, rejectedReg, 1, 1, NOW.minusHours(1));
        addAssignment(9_703_005L, 3, "99.00");
        addAssignment(9_703_005L, 3, "99.00");

        seedTeam(9_701_006L, "旧报名队", membersA);
        long oldReg = 9_702_006L;
        long currentReg = 9_702_016L;
        seedRegistration(oldReg, 9_701_006L, 1, "APPROVED", membersA);
        seedRegistration(currentReg, 9_701_006L, 2, "APPROVED", membersA);
        setCurrentRegistration(9_701_006L, currentReg);
        insertSubmission(9_703_006L, 9_701_006L, oldReg, 1, 1, NOW.minusHours(1));
        addAssignment(9_703_006L, 3, "99.00");
        addAssignment(9_703_006L, 3, "99.00");

        seedTeam(9_701_008L, "仅一名有效队", membersA);
        long oneActiveReg = 9_702_008L;
        seedRegistration(oneActiveReg, 9_701_008L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_008L, oneActiveReg);
        insertSubmission(9_703_009L, 9_701_008L, oneActiveReg, 1, 1, NOW.minusHours(1));
        addAssignment(9_703_009L, 3, "90.00");
        addAssignment(9_703_009L, 4, "150.00");

        seedTeam(9_701_009L, "四项有效队", membersA);
        long fourActiveReg = 9_702_009L;
        seedRegistration(fourActiveReg, 9_701_009L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_009L, fourActiveReg);
        insertSubmission(9_703_010L, 9_701_009L, fourActiveReg, 1, 1, NOW.minusHours(1));
        for (int index = 0; index < 4; index++) {
            addAssignment(9_703_010L, 3, "80.00");
        }

        seedTeam(9_701_010L, "待评脏分队", membersA);
        long pendingReg = 9_702_010L;
        seedRegistration(pendingReg, 9_701_010L, 1, "APPROVED", membersA);
        setCurrentRegistration(9_701_010L, pendingReg);
        insertSubmission(9_703_011L, 9_701_010L, pendingReg, 1, 1, NOW.minusHours(1));
        addAssignment(9_703_011L, 3, "90.00");
        addAssignment(9_703_011L, 2, "200.00");

        long logsBeforeRanking = exportLogCount();
        ReviewVos.ReviewRankingVO ranking = service.ranking(EDITION, null);
        assertThat(exportLogCount()).isEqualTo(logsBeforeRanking);
        assertThat(ranking.completedCount()).isEqualTo(5);
        assertThat(ranking.exportCount()).isEqualTo(5);
        assertThat(ranking.items()).extracting(ReviewVos.ReviewRankingItemVO::teamName)
                .containsExactly("高分归档队", "同分小队", "同分大队", "晚提交队", "旧版本队");
        assertThat(ranking.items()).extracting(ReviewVos.ReviewRankingItemVO::submissionId)
                .containsExactly(
                        "9703001", "9703002", "9703003", "9702999", "9703008");
        assertThat(ranking.items()).extracting(ReviewVos.ReviewRankingItemVO::averageScore)
                .containsExactly("100.00", "90.01", "90.01", "90.01", "80.00");
        assertThat(ranking.items().get(0).schoolName()).isEqualTo("停用学校仍可归档");

        Map<String, Long> countsBefore = businessCounts();
        long logsBeforeExport = exportLogCount();
        ReviewRankingExportFile file = service.export(EDITION, null);
        assertThat(exportLogCount()).isEqualTo(logsBeforeExport + 1);
        assertThat(businessCounts()).isEqualTo(countsBefore);

        assertWorkbookMatches(file, ranking.items());
        Map<String, Object> auditRow = jdbc.queryForMap("""
                SELECT result, params FROM sys_oper_log
                 WHERE created_by = ? AND operation = 'REVIEW_RANKING_EXPORT'
                 ORDER BY id DESC LIMIT 1
                """, TEST_USER);
        assertThat(((Number) auditRow.get("result")).intValue()).isZero();
        String params = (String) auditRow.get("params");
        JsonNode audit = objectMapper.readTree(params);
        assertThat(audit.path("edition_id").asLong()).isEqualTo(EDITION);
        assertThat(audit.path("top_n").asText()).isEmpty();
        assertThat(audit.path("export_count").asLong()).isEqualTo(5);
        assertThat(audit.path("result").asText()).isEqualTo("SUCCESS");
        assertThat(params).doesNotContain("张三", "李四", "赵六");
    }

    @Test
    @DisplayName("真实 MySQL：top_n 截断后才校验成员与学校，停用组织可用、缺组织阻断")
    void validatesSelectedMembersAndSchoolsAfterTopN() throws Exception {
        seedBase(false);
        String validMembers = members(true, ORG_A, "张三");

        long firstReg = insertCompletedTeam(
                9_711_001L, 9_712_001L, 9_713_001L, "第一名", validMembers,
                NOW.minusHours(3), "50.00", "50.00");
        insertCompletedTeam(
                9_711_002L, 9_712_002L, 9_713_002L, "第二名", validMembers,
                NOW.minusHours(2), "45.00", "45.00");
        String invalidLeader = members(false, ORG_A, "李四");
        long thirdReg = insertCompletedTeam(
                9_711_003L, 9_712_003L, 9_713_003L, "第三名", invalidLeader,
                NOW.minusHours(1), "40.00", "40.00");
        assertThat(firstReg).isPositive();
        assertThat(thirdReg).isPositive();

        ReviewVos.ReviewRankingVO selected = service.ranking(EDITION, "2");
        assertThat(selected.completedCount()).isEqualTo(3);
        assertThat(selected.exportCount()).isEqualTo(2);
        assertBiz(() -> service.ranking(EDITION, null), ErrorCode.BUSINESS_CONFLICT);

        String missingSchool = members(true, 9_799_999L, "王五");
        updateMembers(9_712_003L, missingSchool);
        assertBiz(() -> service.ranking(EDITION, null), ErrorCode.BUSINESS_CONFLICT);

        seedSchool(ORG_B, "REX_B", "停用学校仍可归档", 0);
        String disabledSchool = members(true, ORG_B, "王五");
        updateMembers(9_712_003L, disabledSchool);
        ReviewVos.ReviewRankingVO all = service.ranking(EDITION, null);
        assertThat(all.items()).hasSize(3);
        assertThat(all.items().get(2).schoolName()).isEqualTo("停用学校仍可归档");

        long logsBefore = exportLogCount();
        ReviewRankingExportFile file = service.export(EDITION, " 3 ");
        assertThat(exportLogCount()).isEqualTo(logsBefore + 1);
        assertWorkbookMatches(file, all.items());
        JsonNode audit = objectMapper.readTree(jdbc.queryForObject("""
                SELECT params FROM sys_oper_log
                 WHERE created_by = ? AND operation = 'REVIEW_RANKING_EXPORT'
                 ORDER BY id DESC LIMIT 1
                """, String.class, TEST_USER));
        assertThat(audit.path("top_n").asInt()).isEqualTo(3);
        assertThat(audit.path("export_count").asLong()).isEqualTo(3);
    }

    @Test
    @DisplayName("真实 MySQL：空结果、异常总分与缺失提交时间边界")
    void handlesEmptyAndInvalidCompletedRows() {
        seedBase(true);
        ReviewVos.ReviewRankingVO empty = service.ranking(EMPTY_EDITION, null);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.completedCount()).isZero();
        assertThat(empty.exportCount()).isZero();

        long logsBefore = exportLogCount();
        assertBiz(() -> service.export(EMPTY_EDITION, null), ErrorCode.BUSINESS_CONFLICT);
        assertThat(exportLogCount()).isEqualTo(logsBefore);

        long teamId = 9_721_001L;
        long registrationId = 9_722_001L;
        long submissionId = 9_723_001L;
        String members = members(true, ORG_A, "张三");
        seedTeam(teamId, "边界队", members);
        seedRegistration(registrationId, teamId, 1, "APPROVED", members);
        setCurrentRegistration(teamId, registrationId);
        insertSubmission(submissionId, teamId, registrationId, 1, 1, NOW.minusHours(1));
        long firstAssignment = addAssignment(submissionId, 3, "90.00");
        addAssignment(submissionId, 3, "80.00");

        jdbc.update("UPDATE review_assignment SET total_score = NULL WHERE id = ?", firstAssignment);
        assertBiz(() -> service.ranking(EDITION, null), ErrorCode.BUSINESS_CONFLICT);

        jdbc.update("UPDATE review_assignment SET total_score = 150.00 WHERE id = ?",
                firstAssignment);
        assertBiz(() -> service.ranking(EDITION, null), ErrorCode.BUSINESS_CONFLICT);

        jdbc.update("UPDATE review_assignment SET total_score = 90.00 WHERE id = ?",
                firstAssignment);
        jdbc.update("UPDATE work_submission SET submit_time = NULL WHERE id = ?", submissionId);
        assertBiz(() -> service.ranking(EDITION, null), ErrorCode.BUSINESS_CONFLICT);

        jdbc.update("UPDATE work_submission SET submit_time = ? WHERE id = ?",
                NOW.minusHours(1), submissionId);
        ReviewVos.ReviewRankingVO completed = service.ranking(EDITION, null);
        assertThat(completed.items()).singleElement().satisfies(item ->
                assertThat(item.averageScore()).isEqualTo("85.00"));
    }

    @Test
    @DisplayName("真实 MySQL：审计写入失败时事务回滚，HTTP 返回 JSON 错误且无文件")
    void auditFailureRollsBackAndReturnsNoFile() throws Exception {
        seedBase(false);
        String members = members(true, ORG_A, "张三");
        insertCompletedTeam(
                9_731_001L, 9_732_001L, 9_733_001L, "审计回滚队", members,
                NOW.minusHours(1), "90.00", "90.00");
        Map<String, Long> countsBefore = businessCounts();

        ContestAuditService failingAudit = mock(ContestAuditService.class);
        doAnswer(invocation -> {
            auditService.record(
                    invocation.getArgument(0),
                    invocation.getArgument(1),
                    invocation.getArgument(2)
            );
            throw new IllegalStateException("forced audit failure");
        }).when(failingAudit).record(anyLong(), anyString(), any());
        ReviewRankingServiceImpl failingService = service(failingAudit);
        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new ReviewRankingController(failingService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MvcResult response = mockMvc.perform(
                        get("/api/v1/editions/" + EDITION + "/review-ranking/export"))
                .andReturn();

        assertThat(response.getResponse().getStatus()).isEqualTo(500);
        assertThat(response.getResponse().getContentType())
                .contains(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getResponse().getHeader("Content-Disposition")).isNull();
        JsonNode body = objectMapper.readTree(
                response.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("code").asInt()).isEqualTo(ErrorCode.INTERNAL_ERROR.getCode());
        assertThat(exportLogCount()).isZero();
        assertThat(businessCounts()).isEqualTo(countsBefore);
    }

    private ReviewRankingServiceImpl service(ContestAuditService selectedAuditService) {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.requireUserId()).thenReturn(TEST_USER);
        ContestAuthorizationService authorization =
                mock(ContestAuthorizationService.class);
        return new ReviewRankingServiceImpl(
                rankingMapper,
                editionMapper,
                authorization,
                selectedAuditService,
                currentUser,
                excelService,
                objectMapper,
                new TransactionTemplate(transactionManager),
                Clock.fixed(FIXED_INSTANT, BUSINESS_ZONE)
        );
    }

    private void seedBase(boolean withEmptyEdition) {
        seedSchool(ORG_A, "REX_A", "四川演示学校", 1);
        seedContest();
        seedEdition(EDITION, "评审成绩排名测试届次", NOW.minusDays(1), 5);
        if (withEmptyEdition) {
            seedEdition(EMPTY_EDITION, "空数据届次", NOW.minusDays(1), 1);
        }
    }

    private void seedSchool(long id, String code, String name, int status) {
        jdbc.update("""
                INSERT INTO organization (
                  id, org_code, org_name, org_type, province_code,
                  status, created_by, deleted, version
                ) VALUES (?, ?, ?, 'SCHOOL', '510000', ?, 0, 0, 0)
                """, id, code, name, status);
    }

    private void seedContest() {
        jdbc.update("""
                INSERT INTO contest (
                  id, contest_name, series_code, level, created_by, deleted, version
                ) VALUES (?, '评审成绩排名测试竞赛', 'REX_RANKING_2026',
                          'SCHOOL', 0, 0, 0)
                """, CONTEST);
    }

    private void seedEdition(
            long id, String name, LocalDateTime publishStart, int status) {
        jdbc.update("""
                INSERT INTO contest_edition (
                  id, contest_id, owner_org_id, edition_name, year, level,
                  school_id, province_code, status, publish_start,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, 2026, 'SCHOOL', ?, NULL, ?, ?, 0, 0, 0)
                """, id, CONTEST, ORG_A, name, ORG_A, status, publishStart);
    }

    private void seedTeam(long id, String name, String members) {
        jdbc.update("""
                INSERT INTO team (
                  id, edition_id, team_name, team_code, leader_id,
                  status, member_count, created_by, deleted, version
                ) VALUES (?, ?, ?, ?, 0, 1, 1, 0, 0, 0)
                """, id, EDITION, name, "T" + id);
    }

    private void seedRegistration(
            long id, long teamId, int round, String status, String members) {
        jdbc.update("""
                INSERT INTO team_registration (
                  id, team_id, edition_id, round_no, status, members_snapshot,
                  quota_held, track_quota_held, submitted_at,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, ?, 0, 0, NOW(), 0, 0, 0)
                """, id, teamId, EDITION, round, status, members);
    }

    private void setCurrentRegistration(long teamId, long registrationId) {
        jdbc.update("UPDATE team SET current_registration_id = ? WHERE id = ?",
                registrationId, teamId);
    }

    private void insertSubmission(
            long id, long teamId, long registrationId, int version,
            int status, LocalDateTime submitTime) {
        jdbc.update("""
                INSERT INTO work_submission (
                  id, team_id, edition_id, registration_id, version_no,
                  status, submit_time, created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, 0)
                """, id, teamId, EDITION, registrationId, version, status, submitTime);
    }

    private long addAssignment(long submissionId, int status, String score) {
        long id = nextAssignmentId++;
        jdbc.update("""
                INSERT INTO review_assignment (
                  id, edition_id, submission_id, reviewer_id, status,
                  total_score, submitted_at, created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, 0)
                """, id, EDITION, submissionId, id, status,
                score == null ? null : new BigDecimal(score),
                status == 3 ? NOW : null);
        return id;
    }

    private long insertCompletedTeam(
            long teamId, long registrationId, long submissionId, String teamName,
            String members, LocalDateTime submitTime, String score1, String score2) {
        seedTeam(teamId, teamName, members);
        seedRegistration(registrationId, teamId, 1, "APPROVED", members);
        setCurrentRegistration(teamId, registrationId);
        insertSubmission(submissionId, teamId, registrationId, 1, 1, submitTime);
        addAssignment(submissionId, 3, score1);
        addAssignment(submissionId, 3, score2);
        return registrationId;
    }

    private void updateMembers(long registrationId, String members) {
        jdbc.update("UPDATE team_registration SET members_snapshot = ? WHERE id = ?",
                members, registrationId);
    }

    private String members(boolean firstIsLeader, long schoolId, String... names) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (int index = 0; index < names.length; index++) {
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("member_id", index + 1);
            member.put("user_id", null);
            member.put("member_name", names[index]);
            member.put("school_id", schoolId);
            member.put("student_no", "S" + (index + 1));
            member.put("is_leader", index == 0 && firstIsLeader);
            result.add(member);
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long exportLogCount() {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_oper_log
                 WHERE created_by = ? AND operation = 'REVIEW_RANKING_EXPORT'
                """, Long.class, TEST_USER);
        return count == null ? 0L : count;
    }

    private Map<String, Long> businessCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of(
                "work_submission", "team", "team_registration",
                "review_assignment", "review_score", "work_submission_material")) {
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            counts.put(table, count == null ? 0L : count);
        }
        return counts;
    }

    private void assertWorkbookMatches(
            ReviewRankingExportFile file,
            List<ReviewVos.ReviewRankingItemVO> items) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(file.content()))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(items.size() + 1);
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("学校");
            for (int index = 0; index < items.size(); index++) {
                ReviewVos.ReviewRankingItemVO expected = items.get(index);
                Row row = sheet.getRow(index + 1);
                assertThat(row.getCell(0).getNumericCellValue())
                        .isEqualTo(expected.rankNo());
                assertThat(row.getCell(1).getStringCellValue())
                        .isEqualTo(expected.schoolName());
                assertThat(row.getCell(2).getStringCellValue())
                        .isEqualTo(expected.teamName());
                assertThat(row.getCell(3).getStringCellValue())
                        .isEqualTo(String.join("、", expected.memberNames()));
                Cell score = row.getCell(4);
                assertThat(score.getNumericCellValue())
                        .isEqualTo(new BigDecimal(expected.averageScore()).doubleValue());
                assertThat(score.getCellStyle().getDataFormatString()).isEqualTo("0.00");
            }
        }
    }

    private void assertBiz(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BizException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(code.getCode()));
    }

    private void cleanup() {
        jdbc.update("DELETE FROM sys_oper_log WHERE created_by = ?", TEST_USER);
        jdbc.update("DELETE FROM review_assignment WHERE edition_id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("DELETE FROM work_submission WHERE edition_id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("UPDATE team SET current_registration_id = NULL WHERE edition_id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("DELETE FROM team WHERE edition_id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("DELETE FROM team_registration WHERE edition_id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("DELETE FROM contest_edition WHERE id IN (?, ?)",
                EDITION, EMPTY_EDITION);
        jdbc.update("DELETE FROM contest WHERE id = ?", CONTEST);
        jdbc.update("DELETE FROM organization WHERE id IN (?, ?)", ORG_A, ORG_B);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.**.mapper")
    @Import({MybatisPlusConfig.class, SysUserEmailMybatisConfig.class})
    static class TestApplication {

        @Bean
        EmailFieldCryptoService emailFieldCryptoService() {
            return EmailFieldTestSupport.crypto();
        }
    }
}

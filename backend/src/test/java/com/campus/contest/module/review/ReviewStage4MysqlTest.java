package com.campus.contest.module.review;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.config.SysUserEmailMybatisConfig;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.mapper.AvailableReviewerMapper;
import com.campus.contest.module.review.mapper.ReviewAssignmentMapper;
import com.campus.contest.module.review.mapper.ReviewRubricMapper;
import com.campus.contest.module.review.mapper.ReviewScoreMapper;
import com.campus.contest.module.review.service.impl.ReviewManagementServiceImpl;
import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.FileAccessScopeMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMaterialMapper;
import com.campus.contest.module.work.service.impl.FileAccessGuardImpl;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.support.EmailFieldTestSupport;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "RUN_WORK_SUBMISSION_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = ReviewStage4MysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${WORK_SUBMISSION_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_work_submission_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${WORK_SUBMISSION_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${WORK_SUBMISSION_TEST_DB_PASSWORD:root123}",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
@Transactional
class ReviewStage4MysqlTest {
    private static final long EDITION = 1L;
    private static final long TEAM = 9_801_001L;
    private static final long REGISTRATION = 9_801_002L;
    private static final long SUBMISSION = 9_801_010L;
    private static final long REVIEWER = 9_801_101L;
    private static final long TEACHER = 9_801_102L;
    private static final long BLIND_MATERIAL = 9_801_201L;
    private static final long ADMIN_MATERIAL = 9_801_202L;
    private static final long BLIND_FILE = 9_801_301L;
    private static final long ADMIN_FILE = 9_801_302L;
    private static final long ASSIGNMENT = 9_801_401L;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ReviewRubricMapper rubricMapper;
    @Autowired private ReviewAssignmentMapper assignmentMapper;
    @Autowired private ReviewScoreMapper scoreMapper;
    @Autowired private AvailableReviewerMapper reviewerMapper;
    @Autowired private EditionWorkConfigMapper configMapper;
    @Autowired private ContestEditionMapper editionMapper;
    @Autowired private WorkSubmissionMapper submissionMapper;
    @Autowired private WorkSubmissionMaterialMapper submissionMaterialMapper;
    @Autowired private WorkFileMapper workFileMapper;
    @Autowired private FileMapper fileMapper;
    @Autowired private FileAccessScopeMapper fileAccessScopeMapper;
    @Autowired private PlatformTransactionManager transactionManager;

    private ReviewManagementServiceImpl service;
    private FileAccessGuardImpl fileAccessGuard;
    private ContestAuthorizationService authorizationService;

    @BeforeEach
    void setUp() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.requireUserId()).thenReturn(REVIEWER);
        authorizationService = mock(ContestAuthorizationService.class);
        doNothing().when(authorizationService).requireContestEventManageable(any());
        service = new ReviewManagementServiceImpl(
                rubricMapper, assignmentMapper, scoreMapper, reviewerMapper,
                configMapper, editionMapper, submissionMapper, submissionMaterialMapper,
                workFileMapper, fileMapper, authorizationService,
                mock(AuthorizationSnapshotService.class), currentUser,
                TestInfrastructure.passthroughIdempotencyService(),
                mock(ContestAuditService.class),
                new TransactionTemplate(transactionManager),
                Clock.fixed(Instant.parse("2026-12-12T04:00:00Z"),
                        ZoneId.of("Asia/Shanghai"))
        );
        fileAccessGuard = new FileAccessGuardImpl(fileAccessScopeMapper, authorizationService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("真实 MySQL：ASSIGNED/GUIDED 仅访问 BLIND_REVIEW，取消任务立即 404")
    void fileAccessRequiresBlindReviewAndActiveAssignment() {
        seedBaseFixture();
        insertFile(BLIND_FILE, "blind.pdf", BLIND_MATERIAL, 1);
        insertFile(ADMIN_FILE, "admin.pdf", ADMIN_MATERIAL, 2);
        insertAssignment(ASSIGNMENT, REVIEWER, 1, 0);
        doThrow(new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), "not manager"))
                .when(authorizationService).requireEventManageable(anyLong());

        login(REVIEWER, Set.of("REVIEWER"), Set.of("ASSIGNED"));
        FileDO blind = fileMapper.selectById(BLIND_FILE);
        FileDO admin = fileMapper.selectById(ADMIN_FILE);
        assertThatCode(() -> fileAccessGuard.requireDownloadable(blind))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> fileAccessGuard.requireDownloadable(admin))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));

        jdbc.update("UPDATE review_assignment SET status=4, version=version+1 WHERE id=?",
                ASSIGNMENT);
        assertThatThrownBy(() -> fileAccessGuard.requireDownloadable(blind))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));

        login(TEACHER, Set.of("TEACHER"), Set.of("GUIDED"));
        assertThatCode(() -> fileAccessGuard.requireDownloadable(blind))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> fileAccessGuard.requireDownloadable(admin))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName("真实 MySQL：评分覆盖、清空、快照和确认加权总分")
    void scoreSaveClearsAndSubmitCalculatesTotal() {
        seedBaseFixture();
        long first = insertRubric("内容", "60.00", 1);
        long second = insertRubric("创新", "40.00", 2);
        insertAssignment(ASSIGNMENT, REVIEWER, 1, 0);

        var saved = service.saveScores(ASSIGNMENT,
                scoreRequest(0,
                        scoreItem(first, "90.00"),
                        scoreItem(second, "80.00")),
                "stage4-save-all");
        assertThat(saved.totalScore()).isEqualTo("86.00");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM review_score WHERE assignment_id=? AND deleted=0",
                Long.class, ASSIGNMENT)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT dimension_name FROM review_score WHERE assignment_id=? AND rubric_id=?",
                String.class, ASSIGNMENT, first)).isEqualTo("内容");

        var partial = service.saveScores(ASSIGNMENT,
                scoreRequest(1, scoreItem(first, "95.00")),
                "stage4-save-first");
        assertThat(partial.totalScore()).isEqualTo("57.00");
        assertThat(jdbc.queryForObject(
                "SELECT deleted FROM review_score WHERE assignment_id=? AND rubric_id=?",
                Integer.class, ASSIGNMENT, second)).isEqualTo(1);

        var cleared = service.saveScores(ASSIGNMENT,
                scoreRequest(2), "stage4-clear");
        assertThat(cleared.totalScore()).isEqualTo("0.00");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM review_score WHERE assignment_id=? AND deleted=0",
                Long.class, ASSIGNMENT)).isZero();

        service.saveScores(ASSIGNMENT,
                scoreRequest(3,
                        scoreItem(first, "90.00"),
                        scoreItem(second, "80.00")),
                "stage4-save-again");
        ReviewDtos.ReviewSubmitRequest submit = new ReviewDtos.ReviewSubmitRequest();
        submit.setVersion(4);
        assertThat(service.submitReview(
                ASSIGNMENT, submit, "stage4-submit").status()).isEqualTo("SUBMITTED");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM review_assignment WHERE id=?",
                Integer.class, ASSIGNMENT)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT total_score FROM review_assignment WHERE id=?",
                BigDecimal.class, ASSIGNMENT)).isEqualByComparingTo("86.00");
    }

    @Test
    @DisplayName("真实 MySQL：CANCELLED 不进入分母，全部有效任务完成后返回平均分")
    void progressExcludesCancelledAssignments() {
        seedBaseFixture();
        long firstRubric = insertRubric("内容", "100.00", 1);
        insertAssignment(9_801_411L, 9_801_111L, 3, 0);
        insertAssignment(9_801_412L, 9_801_112L, 3, 0);
        insertAssignment(9_801_413L, 9_801_113L, 4, 0);
        jdbc.update("UPDATE review_assignment SET total_score=90.00 WHERE id=9801411");
        jdbc.update("UPDATE review_assignment SET total_score=80.00 WHERE id=9801412");
        insertScore(9_801_411L, firstRubric, "90.00", "内容", "100.00");
        insertScore(9_801_412L, firstRubric, "80.00", "内容", "100.00");

        var page = service.reviewProgress(EDITION, SUBMISSION, 1, 20);

        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.effectiveAssignmentCount()).isEqualTo(2);
            assertThat(item.cancelledCount()).isEqualTo(1);
            assertThat(item.resultsReleased()).isTrue();
            assertThat(item.averageScore()).isEqualTo("85.00");
            assertThat(item.assignmentResults()).hasSize(2);
        });
    }

    @Test
    @DisplayName("真实 MySQL：仅 2～3 个有效且全部提交时释放结果")
    void progressReleaseRequiresTwoToThreeEffectiveAssignments() {
        seedBaseFixture();
        insertAssignment(9_801_421L, 9_801_121L, 3, 0);
        insertAssignment(9_801_422L, 9_801_122L, 4, 0);
        jdbc.update("UPDATE review_assignment SET total_score=90.00 WHERE id=9801421");

        var oneEffective = service.reviewProgress(EDITION, SUBMISSION, 1, 20)
                .items().get(0);
        assertThat(oneEffective.resultsReleased()).isFalse();
        assertThat(oneEffective.averageScore()).isNull();
        assertThat(oneEffective.assignmentResults()).isNull();

        jdbc.update("""
                UPDATE review_assignment
                   SET status=3, total_score=80.00, version=version+1
                 WHERE id=9801422
                """);
        var twoEffective = service.reviewProgress(EDITION, SUBMISSION, 1, 20)
                .items().get(0);
        assertThat(twoEffective.resultsReleased()).isTrue();
        assertThat(twoEffective.averageScore()).isEqualTo("85.00");
        assertThat(twoEffective.assignmentResults()).hasSize(2);

        insertAssignment(9_801_423L, 9_801_123L, 3, 0);
        jdbc.update("UPDATE review_assignment SET total_score=70.00 WHERE id=9801423");
        var threeEffective = service.reviewProgress(EDITION, SUBMISSION, 1, 20)
                .items().get(0);
        assertThat(threeEffective.resultsReleased()).isTrue();
        assertThat(threeEffective.averageScore()).isEqualTo("80.00");
        assertThat(threeEffective.assignmentResults()).hasSize(3);

        insertAssignment(9_801_424L, 9_801_124L, 3, 0);
        jdbc.update("UPDATE review_assignment SET total_score=60.00 WHERE id=9801424");
        var fourEffective = service.reviewProgress(EDITION, SUBMISSION, 1, 20)
                .items().get(0);
        assertThat(fourEffective.effectiveAssignmentCount()).isEqualTo(4);
        assertThat(fourEffective.resultsReleased()).isFalse();
        assertThat(fourEffective.averageScore()).isNull();
        assertThat(fourEffective.assignmentResults()).isNull();
    }

    private void seedBaseFixture() {
        jdbc.update("""
                UPDATE contest_edition
                   SET review_start='2026-12-12 10:00:00',
                       publish_start='2026-12-13 10:00:00',
                       work_deadline='2026-12-12 09:00:00'
                 WHERE id=?
                """, EDITION);
        jdbc.update("""
                INSERT INTO team (id, edition_id, team_name, team_code, leader_id,
                                  teacher_id, status, member_count, created_by, deleted, version)
                VALUES (?, ?, 'stage4 review team', 'S4REVIEW', 9801100,
                        ?, 1, 1, 0, 0, 0)
                """, TEAM, EDITION, TEACHER);
        jdbc.update("""
                INSERT INTO work_submission (
                  id, team_id, edition_id, registration_id, version_no, status,
                  work_title, summary, track_name_snapshot, topic_mode_snapshot,
                  project_name, project_direction, project_description,
                  tech_keywords, innovation_summary, submit_time,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, 1, 1, '阶段四作品', '盲评说明',
                          '校赛赛道', 'NO_TOPIC', '项目', '方向', '描述',
                          'Java', '创新', NOW(), 0, 0, 0)
                """, SUBMISSION, TEAM, EDITION, REGISTRATION);
        insertMaterial(BLIND_MATERIAL, "盲评附件", "FILE", "BLIND_REVIEW");
        insertMaterial(ADMIN_MATERIAL, "管理附件", "FILE", "ADMIN_ONLY");
        jdbc.update("""
                UPDATE edition_work_config
                   SET rubric_frozen_at=DATE_SUB(NOW(), INTERVAL 1 HOUR)
                 WHERE edition_id=?
                """, EDITION);
    }

    private void insertMaterial(long id, String name, String type, String visibility) {
        jdbc.update("""
                INSERT INTO work_submission_material (
                  id, submission_id, edition_material_id, material_name_snapshot,
                  material_type_snapshot, material_mode_snapshot,
                  visibility_snapshot, sort_no_snapshot, url_value,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, 'REQUIRED', ?, ?, ?, 0, 0, 0)
                """, id, SUBMISSION, id, name, type, visibility,
                id == ADMIN_MATERIAL ? 2 : 1,
                "URL".equals(type) ? "https://example.invalid/private" : null);
    }

    private void insertFile(long fileId, String name, long materialId, int sort) {
        jdbc.update("""
                INSERT INTO file (id, original_name, mime_type, file_size, storage_type,
                                  storage_path, uploader_id, created_by, deleted, version)
                VALUES (?, ?, 'application/pdf', 1024, 1, ?, 9801100, 0, 0, 0)
                """, fileId, name, "stage4/" + name);
        jdbc.update("""
                INSERT INTO work_file (
                  file_id, submission_material_id, sort_no, created_by, version
                ) VALUES (?, ?, ?, 0, 0)
                """, fileId, materialId, sort);
    }

    private long insertRubric(String name, String weight, int sort) {
        jdbc.update("""
                INSERT INTO review_rubric (
                  edition_id, dimension_name, weight, score_range, sort_no,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, '0-100', ?, 0, 0, 0)
                """, EDITION, name, weight, sort);
        return jdbc.queryForObject(
                "SELECT id FROM review_rubric WHERE edition_id=? AND dimension_name=?",
                Long.class, EDITION, name);
    }

    private void insertAssignment(long id, long reviewerId, int status, int version) {
        jdbc.update("""
                INSERT INTO review_assignment (
                  id, edition_id, submission_id, reviewer_id, status,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, 0, 0, ?)
                """, id, EDITION, SUBMISSION, reviewerId, status, version);
    }

    private void insertScore(
            long assignmentId, long rubricId, String score, String name, String weight) {
        jdbc.update("""
                INSERT INTO review_score (
                  assignment_id, rubric_id, dimension_name, weight, score,
                  created_by, deleted, version
                ) VALUES (?, ?, ?, ?, ?, 0, 0, 0)
                """, assignmentId, rubricId, name, weight, score);
    }

    private ReviewDtos.ScoreSaveRequest scoreRequest(
            int version, ReviewDtos.ScoreItem... items) {
        ReviewDtos.ScoreSaveRequest request = new ReviewDtos.ScoreSaveRequest();
        request.setVersion(version);
        request.setScores(List.of(items));
        return request;
    }

    private ReviewDtos.ScoreItem scoreItem(long rubricId, String score) {
        ReviewDtos.ScoreItem item = new ReviewDtos.ScoreItem();
        item.setRubricId(String.valueOf(rubricId));
        item.setScore(new BigDecimal(score));
        return item;
    }

    private void login(long userId, Set<String> roles, Set<String> scopes) {
        AuthenticatedUser user = new AuthenticatedUser(
                userId, "stage4-session-" + userId, roles,
                Set.of("file:download"), scopes);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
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

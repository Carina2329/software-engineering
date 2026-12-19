package com.campus.contest.module.review;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.idempotency.IdempotencyScope;
import com.campus.contest.common.idempotency.IdempotencyService;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.entity.ReviewAssignmentDO;
import com.campus.contest.module.review.entity.ReviewRubricDO;
import com.campus.contest.module.review.entity.ReviewScoreDO;
import com.campus.contest.module.review.mapper.AvailableReviewerMapper;
import com.campus.contest.module.review.mapper.AvailableReviewerRow;
import com.campus.contest.module.review.mapper.ReviewAssignmentMapper;
import com.campus.contest.module.review.mapper.ReviewRubricMapper;
import com.campus.contest.module.review.mapper.ReviewScoreMapper;
import com.campus.contest.module.review.service.impl.ReviewManagementServiceImpl;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.WorkFileDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.entity.WorkSubmissionMaterialDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMaterialMapper;
import com.campus.contest.security.CurrentUserProvider;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReviewManagementServiceImplTest {
    private static final Long USER = 7L;
    private static final Long EDITION = 30L;
    private static final Long OTHER_EDITION = 31L;
    private static final Long CONFIG = 40L;
    private static final Long RUBRIC = 50L;
    private static final Long SUBMISSION = 60L;
    private static final int PENDING = 1;
    private static final int IN_PROGRESS = 2;
    private static final int SUBMITTED = 3;
    private static final int CANCELLED = 4;
    private static final String BLIND_MATERIAL = "盲评材料";
    private static final String BLIND_VISIBILITY = "BLIND_REVIEW";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);

    @Mock private ReviewRubricMapper rubricMapper;
    @Mock private ReviewAssignmentMapper assignmentMapper;
    @Mock private ReviewScoreMapper scoreMapper;
    @Mock private AvailableReviewerMapper reviewerMapper;
    @Mock private EditionWorkConfigMapper configMapper;
    @Mock private ContestEditionMapper editionMapper;
    @Mock private WorkSubmissionMapper submissionMapper;
    @Mock private WorkSubmissionMaterialMapper submissionMaterialMapper;
    @Mock private WorkFileMapper workFileMapper;
    @Mock private FileMapper fileMapper;
    @Mock private ContestAuthorizationService authorizationService;
    @Mock private AuthorizationSnapshotService snapshotService;
    @Mock private CurrentUserProvider currentUserProvider;
    @Mock private ContestAuditService auditService;

    private ReviewManagementServiceImpl service;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ReviewRubricDO.class);
        TableInfoHelper.initTableInfo(assistant, ReviewAssignmentDO.class);
        TableInfoHelper.initTableInfo(assistant, ReviewScoreDO.class);
        TableInfoHelper.initTableInfo(assistant, EditionWorkConfigDO.class);
        service = serviceWith(TestInfrastructure.passthroughIdempotencyService());
        lenient().when(currentUserProvider.requireUserId()).thenReturn(USER);
        lenient().when(editionMapper.selectById(EDITION)).thenReturn(edition());
    }

    @Test
    @DisplayName("EP-052 使用 rubric:list 读取全局版本和冻结时间")
    void listRubricsReturnsGlobalConfigurationMetadata() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("ADMIN"));
        when(configMapper.selectByEditionId(EDITION)).thenReturn(config(5, NOW));
        when(rubricMapper.selectActiveByEdition(EDITION)).thenReturn(List.of(rubric(2)));

        var result = service.listRubrics(EDITION);

        assertThat(result.rubricVersion()).isEqualTo(5);
        assertThat(result.rubricFrozenAt()).isEqualTo(NOW.atOffset(java.time.ZoneOffset.ofHours(8)));
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(String.valueOf(RUBRIC));
            assertThat(item.version()).isEqualTo(2);
        });
        verify(authorizationService).requireContestEventManageable(any());
    }

    @Test
    @DisplayName("EP-052 评委只凭 rubric:list 和本人任务读取维度元数据")
    void reviewerCanReadRubricMetadataWithoutEditionUpdateAuthority() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("REVIEWER"));
        when(assignmentMapper.selectByReviewer(USER))
                .thenReturn(List.of(assignment(1L, USER, PENDING)));
        when(configMapper.selectByEditionId(EDITION)).thenReturn(config(2, null));
        when(rubricMapper.selectActiveByEdition(EDITION)).thenReturn(List.of(rubric(1)));

        var result = service.listRubrics(EDITION);

        assertThat(result.rubricVersion()).isEqualTo(2);
        assertThat(result.items()).hasSize(1);
        verify(authorizationService, never()).requireContestEventManageable(any());
    }

    @Test
    @DisplayName("EP-053 创建维度返回独立行版本并递增届次全局 rubric_version")
    void createRubricTracksIndependentGlobalVersion() {
        when(configMapper.selectByEditionIdForUpdate(EDITION)).thenReturn(config(4, null));
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(List.of());
        when(rubricMapper.insert(any(ReviewRubricDO.class))).thenAnswer(invocation -> {
            invocation.<ReviewRubricDO>getArgument(0).setId(RUBRIC);
            return 1;
        });
        when(configMapper.update(isNull(), any())).thenReturn(1);

        ReviewDtos.RubricCreateRequest request = rubricCreateRequest("a".repeat(64), "100.00");
        var result = service.createRubric(EDITION, request, "create-rubric");

        assertThat(result.version()).isZero();
        assertThat(result.rubricVersion()).isEqualTo(5);
        verify(auditService).record(eq(USER), eq("REVIEW_RUBRIC_CREATE"), any());
    }

    @Test
    @DisplayName("评分维度名称 65 字符返回 400")
    void createRubricRejectsNameLongerThan64() {
        ReviewDtos.RubricCreateRequest request = rubricCreateRequest("a".repeat(65), "100.00");

        assertThatThrownBy(() -> service.createRubric(EDITION, request, "too-long"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
        verify(configMapper, never()).selectByEditionIdForUpdate(any());
    }

    @Test
    @DisplayName("EP-054 未传 description 时保留旧值")
    void updateRubricPreservesDescriptionWhenOmitted() {
        ReviewRubricDO row = rubric(2);
        row.setDescription("保留说明");
        when(rubricMapper.selectById(RUBRIC)).thenReturn(row);
        when(configMapper.selectByEditionIdForUpdate(EDITION)).thenReturn(config(5, null));
        when(rubricMapper.selectByIdForUpdate(RUBRIC)).thenReturn(row);
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(List.of(row));
        when(rubricMapper.update(isNull(), any())).thenReturn(1);
        when(configMapper.update(isNull(), any())).thenReturn(1);

        ReviewDtos.RubricUpdateRequest request = new ReviewDtos.RubricUpdateRequest();
        request.setVersion(2);
        request.setWeight("90.00");
        var result = service.updateRubric(RUBRIC, request, "update-rubric");

        assertThat(result.version()).isEqualTo(3);
        assertThat(result.rubricVersion()).isEqualTo(6);
        ArgumentCaptor<AbstractWrapper> captor = wrapperCaptor();
        verify(rubricMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains("保留说明");
        verify(auditService).record(eq(USER), eq("REVIEW_RUBRIC_UPDATE"), any());
    }

    @Test
    @DisplayName("EP-114 先锁全局配置，再按行自身 version 删除")
    void deleteUsesConfigThenRowLocksAndIndependentVersions() {
        ReviewRubricDO row = rubric(2);
        ReviewRubricDO other = rubric(0);
        other.setId(51L);
        other.setDimensionName("其他");
        when(rubricMapper.selectById(RUBRIC)).thenReturn(row);
        when(configMapper.selectByEditionIdForUpdate(EDITION)).thenReturn(config(5, null));
        when(rubricMapper.selectByIdForUpdate(RUBRIC)).thenReturn(row);
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(List.of(row, other));
        when(rubricMapper.update(isNull(), any())).thenReturn(1);
        when(configMapper.update(isNull(), any())).thenReturn(1);

        var result = service.deleteRubric(RUBRIC, 5, "delete-rubric");

        assertThat(result.rubricVersion()).isEqualTo(6);
        InOrder order = inOrder(configMapper, rubricMapper);
        order.verify(configMapper).selectByEditionIdForUpdate(EDITION);
        order.verify(rubricMapper).selectByIdForUpdate(RUBRIC);
        ArgumentCaptor<AbstractWrapper> captor = wrapperCaptor();
        verify(rubricMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains(3);
        verify(auditService).record(eq(USER), eq("REVIEW_RUBRIC_DELETE"), any());
    }

    @Test
    @DisplayName("EP-114 全局 rubric_version 过期时不锁维度行")
    void deleteRejectsStaleGlobalVersionBeforeRowLock() {
        ReviewRubricDO row = rubric(2);
        when(rubricMapper.selectById(RUBRIC)).thenReturn(row);
        when(configMapper.selectByEditionIdForUpdate(EDITION)).thenReturn(config(5, null));

        assertThatThrownBy(() -> service.deleteRubric(RUBRIC, 4, "stale"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(rubricMapper, never()).selectByIdForUpdate(any());
        verify(rubricMapper, never()).update(any(), any());
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("评分维度冻结后禁止新增、修改和删除")
    void frozenRubricConfigurationRejectsWrites() {
        when(configMapper.selectByEditionIdForUpdate(EDITION))
                .thenReturn(config(5, NOW.minusMinutes(1)));

        assertThatThrownBy(() -> service.createRubric(
                EDITION, rubricCreateRequest("论文质量", "100.00"), "frozen-create"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(rubricMapper, never()).insert(any(ReviewRubricDO.class));
        verify(auditService, never()).record(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    @DisplayName("EP-056 首次分配支持 2～3 名评委并冻结维度")
    void assignmentCreatesInitialTwoOrThreeReviewers(int reviewerCount) {
        stubAssignmentPrerequisites(List.of(), reviewerIds(101, reviewerCount), null);
        when(configMapper.update(isNull(), any())).thenReturn(1);

        var result = service.assign(
                assignmentRequest(String.valueOf(SUBMISSION),
                        reviewerIds(101, reviewerCount).toArray(String[]::new)),
                "assign-initial-" + reviewerCount);

        assertThat(result.createdCount()).isEqualTo(reviewerCount);
        verify(assignmentMapper, times(reviewerCount)).insert(any(ReviewAssignmentDO.class));
        verify(configMapper).update(isNull(), any());
        verify(auditService).record(eq(USER), eq("REVIEW_ASSIGNMENT_CREATE"), any());
    }

    @Test
    @DisplayName("EP-056 已有 2 名有效评委时补分配只能增加 1 名")
    void supplementAllowsExactlyOneReviewer() {
        ReviewAssignmentDO first = assignment(1L, 101L, 1);
        ReviewAssignmentDO second = assignment(2L, 102L, 2);
        stubAssignmentPrerequisites(List.of(first, second), List.of("103"), NOW.minusDays(1));

        var result = service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "103"), "supplement");

        assertThat(result.createdCount()).isEqualTo(1);
        verify(assignmentMapper).insert(any(ReviewAssignmentDO.class));
        verify(auditService).record(eq(USER), eq("REVIEW_ASSIGNMENT_CREATE"), any());
    }

    @Test
    @DisplayName("EP-056 已有 3 名有效评委时不得继续补分配")
    void supplementBeyondThreeReviewersIsRejected() {
        stubAssignmentPrerequisites(List.of(
                assignment(1L, 101L, 1),
                assignment(2L, 102L, 2),
                assignment(3L, 103L, 3)
        ), List.of("104"), NOW.minusDays(1));

        assertThatThrownBy(() -> service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "104"), "too-many"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(assignmentMapper, never()).insert(any(ReviewAssignmentDO.class));
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("仅有 CANCELLED 历史任务时仍按首次分配处理")
    void cancelledHistoryDoesNotCountAsEffectiveReviewer() {
        ReviewAssignmentDO cancelled = assignment(1L, 99L, 4);
        stubAssignmentPrerequisites(
                List.of(cancelled), List.of("101", "102"), NOW.minusDays(1));

        var result = service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102"),
                "cancelled-history");

        assertThat(result.createdCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("EP-056 同一 items[] 中 submission_id 重复返回 400")
    void duplicateSubmissionIdsAreRejected() {
        ReviewDtos.AssignmentCreateRequest request =
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102");
        request.setItems(List.of(request.getItems().get(0),
                assignmentItem(String.valueOf(SUBMISSION), "103")));

        assertThatThrownBy(() -> service.assign(request, "duplicate"))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode());
                    assertThat(error.getMessage()).contains("submission_id");
                });
        verify(configMapper, never()).selectByEditionIdForUpdate(any());
    }

    @Test
    @DisplayName("EP-056 review_start 缺失时禁止分配")
    void assignmentRejectsMissingReviewStart() {
        ContestEditionDO invalid = edition();
        invalid.setReviewStart(null);
        when(editionMapper.selectById(EDITION)).thenReturn(invalid);

        assertThatThrownBy(() -> service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102"),
                "missing-review-start"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(configMapper, never()).selectByEditionIdForUpdate(any());
    }

    @Test
    @DisplayName("EP-056 时间未满足 work_deadline < review_start < publish_start 时禁止分配")
    void assignmentRejectsInvalidReviewTimeOrder() {
        ContestEditionDO invalid = edition();
        invalid.setReviewStart(invalid.getWorkDeadline().minusMinutes(1));
        when(editionMapper.selectById(EDITION)).thenReturn(invalid);

        assertThatThrownBy(() -> service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102"),
                "invalid-review-order"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(configMapper, never()).selectByEditionIdForUpdate(any());
    }

    @Test
    @DisplayName("范围外管理员不能分配评审")
    void assignmentRequiresEditionManagementScope() {
        doThrow(new BizException(
                ErrorCode.DATA_FORBIDDEN.getCode(), "无权管理该赛事"))
                .when(authorizationService).requireContestEventManageable(any());

        assertThatThrownBy(() -> service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102"),
                "out-of-scope"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.DATA_FORBIDDEN.getCode()));
        verify(configMapper, never()).selectByEditionIdForUpdate(any());
    }

    @Test
    @DisplayName("EP-056 可用评委列表未包含指定评委时拒绝分配")
    void assignmentRejectsReviewerConflictOrUnavailableReviewer() {
        stubAssignmentPrerequisites(List.of(), List.of("101"), null);

        assertThatThrownBy(() -> service.assign(
                assignmentRequest(String.valueOf(SUBMISSION), "101", "102"),
                "reviewer-conflict"))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode());
                    assertThat(error.getMessage()).contains("冲突");
                });
        verify(assignmentMapper, never()).insert(any(ReviewAssignmentDO.class));
    }

    @Test
    @DisplayName("EP-055 评委只能看到本人的任务")
    void reviewerCanOnlySeeOwnAssignments() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("REVIEWER"));
        ReviewAssignmentDO own = assignment(1L, USER, 1);
        own.setEditionId(EDITION);
        ReviewAssignmentDO other = assignment(2L, 99L, 1);
        other.setEditionId(EDITION);
        when(assignmentMapper.selectByReviewer(USER)).thenReturn(List.of(own, other));
        when(submissionMapper.selectById(SUBMISSION)).thenReturn(submission());
        ContestEditionDO edition = scoringEdition();
        edition.setEditionName("2026 创新挑战赛");
        when(editionMapper.selectById(EDITION)).thenReturn(edition);
        when(editionMapper.selectContestNameByEditionId(EDITION)).thenReturn("全国创新挑战赛");
        when(rubricMapper.selectActiveByEdition(EDITION)).thenReturn(List.of(rubric(0)));
        when(scoreMapper.selectActiveByAssignmentId(1L))
                .thenReturn(List.of(score(RUBRIC, "88.00", "100.00")));

        var result = service.listAssignments(null, null, null, 1, 20, null);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement()
                .satisfies(item -> {
                    assertThat(item.reviewerId()).isEqualTo(String.valueOf(USER));
                    assertThat(item.contestName()).isEqualTo("全国创新挑战赛");
                    assertThat(item.editionName()).isEqualTo("2026 创新挑战赛");
                    assertThat(item.workTitle()).isEqualTo("测试作品");
                    assertThat(item.completedDimensions()).isEqualTo(1);
                    assertThat(item.totalDimensions()).isEqualTo(1);
                    assertThat(item.reviewStart()).isEqualTo(
                            NOW.minusHours(1).atOffset(java.time.ZoneOffset.ofHours(8)));
                    assertThat(item.publishStart()).isEqualTo(
                            NOW.plusDays(1).atOffset(java.time.ZoneOffset.ofHours(8)));
                });
    }

    @Test
    @DisplayName("EP-055 评委任务列表不展示管理员取消的任务")
    void reviewerTaskListExcludesCancelledAssignments() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("REVIEWER"));
        List<ReviewAssignmentDO> rows = new ArrayList<>();
        for (int status : List.of(CANCELLED, PENDING, SUBMITTED, IN_PROGRESS)) {
            ReviewAssignmentDO row = assignment(100L + status, USER, status);
            row.setEditionId(EDITION);
            rows.add(row);
        }
        when(assignmentMapper.selectByReviewer(USER)).thenReturn(rows);

        var result = service.listAssignments(null, null, null, 1, 20, null);

        assertThat(result.total()).isEqualTo(3);
        assertThat(result.items())
                .extracting(ReviewVos.AssignmentItemVO::status)
                .containsExactly("PENDING", "IN_PROGRESS", "SUBMITTED");
    }

    @Test
    @DisplayName("EP-055 管理员仍可查看已取消任务作为调度历史")
    void adminTaskListKeepsCancelledAssignments() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("ADMIN"));
        ReviewAssignmentDO cancelled = assignment(1L, 101L, CANCELLED);
        cancelled.setEditionId(EDITION);
        when(assignmentMapper.selectAll()).thenReturn(List.of(cancelled));

        var result = service.listAssignments(null, null, "CANCELLED", 1, 20, null);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement()
                .satisfies(item -> assertThat(item.status()).isEqualTo("CANCELLED"));
    }

    @Test
    @DisplayName("EP-055 管理员列表只保留本人赛事管理范围内的任务")
    void adminAssignmentListIsFilteredByEditionScope() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("ADMIN"));
        ReviewAssignmentDO visible = assignment(1L, 101L, 1);
        visible.setEditionId(EDITION);
        ReviewAssignmentDO otherScope = assignment(2L, 102L, 1);
        otherScope.setEditionId(OTHER_EDITION);
        when(assignmentMapper.selectAll()).thenReturn(List.of(visible, otherScope));

        var result = service.listAssignments(null, null, null, 1, 20, "-created_at");

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement()
                .satisfies(item -> assertThat(item.id()).isEqualTo("1"));
    }

    @Test
    @DisplayName("EP-055 非白名单 sort 返回 400")
    void assignmentListRejectsUnknownSort() {
        when(snapshotService.loadRequired(USER)).thenReturn(snapshot("REVIEWER"));
        when(assignmentMapper.selectByReviewer(USER)).thenReturn(List.of());

        assertThatThrownBy(() ->
                service.listAssignments(null, null, null, 1, 20, "edition_id"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-115 可用评审查询受赛事管理范围约束并返回筛选结果")
    void availableReviewersUsesManagedSubmissionAndConflictFilter() {
        when(submissionMapper.selectById(SUBMISSION)).thenReturn(submission());
        when(reviewerMapper.selectAvailable(SUBMISSION, "张", 20))
                .thenReturn(List.of(new AvailableReviewerRow(101L, "张老师")));

        var result = service.availableReviewers(SUBMISSION, " 张 ", 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.reviewerId()).isEqualTo("101");
            assertThat(item.reviewerName()).isEqualTo("张老师");
        });
        verify(authorizationService).requireContestEventManageable(any(ContestEditionDO.class));
    }

    @Test
    @DisplayName("EP-116 在 publish_start 前取消 PENDING / IN_PROGRESS 并写审计")
    void cancelUpdatesStateAndAuditBeforePublish() {
        ReviewAssignmentDO row = assignment(1L, 101L, 2);
        row.setEditionId(EDITION);
        row.setVersion(3);
        when(assignmentMapper.selectByIdForUpdate(1L)).thenReturn(row);
        when(assignmentMapper.update(isNull(), any())).thenReturn(1);

        ReviewDtos.CancelRequest request = new ReviewDtos.CancelRequest();
        request.setVersion(3);
        request.setCancelReason("重复任务");
        var result = service.cancel(1L, request, "cancel");

        assertThat(result.status()).isEqualTo("CANCELLED");
        assertThat(result.version()).isEqualTo(4);
        ArgumentCaptor<AbstractWrapper> captor = assignmentWrapperCaptor();
        verify(assignmentMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains("重复任务", 4, USER);
        verify(auditService).record(eq(USER), eq("REVIEW_ASSIGNMENT_CANCEL"), any());
    }

    @Test
    @DisplayName("EP-116 publish_start 后不能取消")
    void cancelRejectedAtPublishStart() {
        ReviewAssignmentDO row = assignment(1L, 101L, 1);
        row.setEditionId(EDITION);
        when(assignmentMapper.selectByIdForUpdate(1L)).thenReturn(row);
        ContestEditionDO published = edition();
        published.setPublishStart(NOW);
        when(editionMapper.selectById(EDITION)).thenReturn(published);

        ReviewDtos.CancelRequest request = new ReviewDtos.CancelRequest();
        request.setVersion(0);
        request.setCancelReason("过期取消");

        assertThatThrownBy(() -> service.cancel(1L, request, "cancel-late"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(assignmentMapper, never()).update(any(), any());
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("EP-116 已提交任务不能取消")
    void submittedAssignmentCannotBeCancelled() {
        ReviewAssignmentDO row = assignment(1L, 101L, 3);
        row.setEditionId(EDITION);
        row.setVersion(2);
        when(assignmentMapper.selectByIdForUpdate(1L)).thenReturn(row);
        ReviewDtos.CancelRequest request = new ReviewDtos.CancelRequest();
        request.setVersion(2);
        request.setCancelReason("不允许取消");

        assertThatThrownBy(() -> service.cancel(1L, request, "cancel-submitted"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(assignmentMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("EP-054 相同幂等键但 description 不同返回 40002")
    void updateIdempotencyFingerprintIncludesDescription() {
        ReviewManagementServiceImpl strict = serviceWith(new StrictIdempotencyService());
        ReviewRubricDO row = rubric(2);
        row.setDescription("原说明");
        when(rubricMapper.selectById(RUBRIC)).thenReturn(row);
        when(configMapper.selectByEditionIdForUpdate(EDITION)).thenReturn(config(5, null));
        when(rubricMapper.selectByIdForUpdate(RUBRIC)).thenReturn(row);
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(List.of(row));
        when(rubricMapper.update(isNull(), any())).thenReturn(1);
        when(configMapper.update(isNull(), any())).thenReturn(1);

        ReviewDtos.RubricUpdateRequest first = new ReviewDtos.RubricUpdateRequest();
        first.setVersion(2);
        first.setDescription("说明 A");
        strict.updateRubric(RUBRIC, first, "same-update-key");

        ReviewDtos.RubricUpdateRequest changed = new ReviewDtos.RubricUpdateRequest();
        changed.setVersion(2);
        changed.setDescription("说明 B");
        assertThatThrownBy(() -> strict.updateRubric(RUBRIC, changed, "same-update-key"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT.getCode()));
        verify(rubricMapper, times(1)).update(isNull(), any());
        verify(auditService, times(1)).record(eq(USER), eq("REVIEW_RUBRIC_UPDATE"), any());
    }

    @Test
    @DisplayName("EP-116 相同幂等键但 cancel_reason 不同返回 40002")
    void cancelIdempotencyFingerprintIncludesReason() {
        ReviewManagementServiceImpl strict = serviceWith(new StrictIdempotencyService());
        ReviewAssignmentDO row = assignment(1L, 101L, 1);
        row.setEditionId(EDITION);
        row.setVersion(0);
        when(assignmentMapper.selectByIdForUpdate(1L)).thenReturn(row);
        when(assignmentMapper.update(isNull(), any())).thenReturn(1);

        ReviewDtos.CancelRequest first = new ReviewDtos.CancelRequest();
        first.setVersion(0);
        first.setCancelReason("原因 A");
        strict.cancel(1L, first, "same-cancel-key");

        ReviewDtos.CancelRequest changed = new ReviewDtos.CancelRequest();
        changed.setVersion(0);
        changed.setCancelReason("原因 B");
        assertThatThrownBy(() -> strict.cancel(1L, changed, "same-cancel-key"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode())
                                .isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT.getCode()));
        verify(assignmentMapper, times(1)).update(isNull(), any());
        verify(auditService, times(1)).record(eq(USER), eq("REVIEW_ASSIGNMENT_CANCEL"), any());
    }

    @Test
    @DisplayName("items 中包含 null 项返回 400")
    void nullAssignmentItemIsRejected() {
        ReviewDtos.AssignmentCreateRequest request = new ReviewDtos.AssignmentCreateRequest();
        request.setEditionId(String.valueOf(EDITION));
        request.setItems(java.util.Collections.singletonList(null));

        assertThatThrownBy(() -> service.assign(request, "null-item"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("reviewer_ids 为 null 时返回 400 而不是 NPE")
    void nullReviewerIdsAreRejected() {
        ReviewDtos.AssignmentItem item = new ReviewDtos.AssignmentItem();
        item.setSubmissionId(String.valueOf(SUBMISSION));
        item.setReviewerIds(null);
        ReviewDtos.AssignmentCreateRequest request = new ReviewDtos.AssignmentCreateRequest();
        request.setEditionId(String.valueOf(EDITION));
        request.setItems(List.of(item));

        assertThatThrownBy(() -> service.assign(request, "null-reviewers"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @Test
    @DisplayName("EP-057 盲评只返回 BLIND_REVIEW 材料且不暴露原始文件名")
    void blindSubmissionOnlyReturnsBlindReviewMaterials() {
        ReviewAssignmentDO assignment = assignment(1L, USER, IN_PROGRESS);
        assignment.setVersion(2);
        assignment.setTotalScore(new BigDecimal("88.00"));
        when(assignmentMapper.selectById(1L)).thenReturn(assignment);
        when(submissionMapper.selectById(SUBMISSION)).thenReturn(submission());
        ContestEditionDO edition = scoringEdition();
        edition.setEditionName("2026 创新挑战赛");
        when(editionMapper.selectById(EDITION)).thenReturn(edition);
        when(editionMapper.selectContestNameByEditionId(EDITION)).thenReturn("全国创新挑战赛");
        when(rubricMapper.selectActiveByEdition(EDITION)).thenReturn(List.of(rubric(0)));
        when(scoreMapper.selectActiveByAssignmentId(1L))
                .thenReturn(List.of(score(RUBRIC, "90.00", "80.00")));
        WorkSubmissionMaterialDO blind = material(61L, BLIND_VISIBILITY);
        WorkSubmissionMaterialDO adminOnly = material(62L, "ADMIN_ONLY");
        when(submissionMaterialMapper.selectBySubmissionId(SUBMISSION))
                .thenReturn(List.of(blind, adminOnly));
        WorkFileDO link = new WorkFileDO();
        link.setSubmissionMaterialId(61L);
        link.setFileId(99L);
        link.setSortNo(2);
        when(workFileMapper.selectBySubmissionMaterialId(61L)).thenReturn(List.of(link));
        FileDO file = new FileDO();
        file.setId(99L);
        file.setOriginalName("secret-original-name.pdf");
        file.setMimeType("application/pdf");
        file.setFileSize(1024L);
        file.setDeleted(0);
        when(fileMapper.selectBatchIds(any())).thenReturn(List.of(file));

        var result = service.blindSubmission(1L);

        assertThat(result.materials()).singleElement().satisfies(material -> {
            assertThat(material.materialName()).isEqualTo(BLIND_MATERIAL);
            assertThat(material.files()).singleElement().satisfies(blindFile -> {
                assertThat(blindFile.fileId()).isEqualTo("99");
                assertThat(blindFile.mimeType()).isEqualTo("application/pdf");
            });
        });
        assertThat(result.canScore()).isTrue();
        assertThat(result.trackNameSnapshot()).isEqualTo("校赛赛道");
        assertThat(result.contestName()).isEqualTo("全国创新挑战赛");
        assertThat(result.editionName()).isEqualTo("2026 创新挑战赛");
        assertThat(result.reviewStart()).isEqualTo(
                NOW.minusHours(1).atOffset(java.time.ZoneOffset.ofHours(8)));
        assertThat(result.publishStart()).isEqualTo(
                NOW.plusDays(1).atOffset(java.time.ZoneOffset.ofHours(8)));
    }

    @Test
    @DisplayName("EP-057 已取消任务统一返回 404")
    void cancelledBlindSubmissionIsNotFound() {
        ReviewAssignmentDO assignment = assignment(1L, USER, CANCELLED);
        when(assignmentMapper.selectById(1L)).thenReturn(assignment);

        assertThatThrownBy(() -> service.blindSubmission(1L))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName("EP-058 覆盖保存会清空省略维度并写入快照和加权总分")
    void saveScoresClearsOmittedDimensionAndSnapshotsFields() {
        ReviewRubricDO first = rubric(0);
        first.setWeight(new BigDecimal("60.00"));
        ReviewRubricDO second = rubric(0);
        second.setId(51L);
        second.setDimensionName("创新性");
        second.setWeight(new BigDecimal("40.00"));
        second.setSortNo(2);
        ReviewScoreDO firstScore = score(RUBRIC, "70.00", "60.00");
        firstScore.setId(70L);
        ReviewScoreDO secondScore = score(51L, "80.00", "40.00");
        secondScore.setId(71L);
        stubScoreSave(first, second, List.of(firstScore, secondScore));
        when(scoreMapper.updateSnapshot(
                any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(scoreMapper.softDelete(any(), any(), any(), any())).thenReturn(1);
        when(assignmentMapper.update(isNull(), any())).thenReturn(1);
        ReviewDtos.ScoreSaveRequest request = scoreRequest(0,
                scoreItem(String.valueOf(RUBRIC), "90.00", "重点评分"));

        var result = service.saveScores(1L, request, "save-scores");

        assertThat(result.totalScore()).isEqualTo("54.00");
        assertThat(result.status()).isEqualTo("IN_PROGRESS");
        verify(scoreMapper).updateSnapshot(
                any(), any(), any(), any(), any(), any(), any(), any());
        verify(scoreMapper).softDelete(any(), any(), any(), any());
        verify(auditService).record(eq(USER), eq("REVIEW_SCORE_SAVE"), any());
    }

    @Test
    @DisplayName("EP-058 review_start 前禁止写入评分")
    void saveScoresRejectedBeforeReviewStart() {
        ContestEditionDO edition = scoringEdition();
        edition.setReviewStart(NOW.plusHours(1));
        when(editionMapper.selectById(EDITION)).thenReturn(edition);
        stubScoreSave(rubric(0), null, List.of());
        ReviewDtos.ScoreSaveRequest request = scoreRequest(0);

        assertThatThrownBy(() -> service.saveScores(1L, request, "too-early"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(scoreMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("EP-059 缺失任一有效维度评分时不能提交")
    void submitRequiresEveryActiveDimension() {
        ReviewRubricDO second = rubric(0);
        second.setId(51L);
        second.setDimensionName("创新性");
        second.setWeight(new BigDecimal("40.00"));
        stubSubmitReview(rubric(0), second,
                List.of(score(RUBRIC, "90.00", "60.00")));
        ReviewDtos.ReviewSubmitRequest request = new ReviewDtos.ReviewSubmitRequest();
        request.setVersion(0);

        assertThatThrownBy(() -> service.submitReview(1L, request, "incomplete"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.BUSINESS_CONFLICT.getCode()));
        verify(assignmentMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("EP-059 全部维度确认后写入加权总分并固定 SUBMITTED")
    void submitCalculatesWeightedTotal() {
        ReviewRubricDO first = rubric(0);
        first.setWeight(new BigDecimal("60.00"));
        ReviewRubricDO second = rubric(0);
        second.setId(51L);
        second.setDimensionName("创新性");
        second.setWeight(new BigDecimal("40.00"));
        stubSubmitReview(first, second, List.of(
                score(RUBRIC, "90.00", "60.00"),
                score(51L, "80.00", "40.00")
        ));
        when(assignmentMapper.update(isNull(), any())).thenReturn(1);
        ReviewDtos.ReviewSubmitRequest request = new ReviewDtos.ReviewSubmitRequest();
        request.setVersion(0);

        var result = service.submitReview(1L, request, "submit-all");

        assertThat(result.status()).isEqualTo("SUBMITTED");
        ArgumentCaptor<AbstractWrapper> captor = assignmentWrapperCaptor();
        verify(assignmentMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains(new BigDecimal("86.00"), SUBMITTED);
        verify(auditService).record(eq(USER), eq("REVIEW_SCORE_SUBMIT"), any());
    }

    @Test
    @DisplayName("EP-059 加权总分出现第三位小数时按 HALF_UP 保留两位")
    void submitRoundsWeightedTotalHalfUp() {
        ReviewRubricDO first = rubric(0);
        first.setWeight(new BigDecimal("30.00"));
        ReviewRubricDO second = rubric(0);
        second.setId(51L);
        second.setDimensionName("方法与技术实现");
        second.setWeight(new BigDecimal("40.00"));
        second.setSortNo(2);
        ReviewRubricDO third = rubric(0);
        third.setId(52L);
        third.setDimensionName("创新性与展示效果");
        third.setWeight(new BigDecimal("30.00"));
        third.setSortNo(3);
        when(assignmentMapper.selectById(1L)).thenReturn(assignment(1L, USER, IN_PROGRESS));
        when(editionMapper.selectById(EDITION)).thenReturn(scoringEdition());
        when(configMapper.selectByEditionIdForUpdate(EDITION))
                .thenReturn(config(5, NOW.minusDays(1)));
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION))
                .thenReturn(List.of(first, second, third));
        when(submissionMapper.selectByIdForUpdate(SUBMISSION)).thenReturn(submission());
        when(assignmentMapper.selectByIdForUpdate(1L))
                .thenReturn(assignment(1L, USER, IN_PROGRESS));
        when(scoreMapper.selectActiveByAssignmentId(1L)).thenReturn(List.of(
                score(50L, "88.00", "30.00"),
                score(51L, "76.50", "40.00"),
                score(52L, "91.25", "30.00")
        ));
        when(assignmentMapper.update(isNull(), any())).thenReturn(1);
        ReviewDtos.ReviewSubmitRequest request = new ReviewDtos.ReviewSubmitRequest();
        request.setVersion(0);

        service.submitReview(1L, request, "submit-half-up");

        ArgumentCaptor<AbstractWrapper> captor = assignmentWrapperCaptor();
        verify(assignmentMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains(new BigDecimal("84.38"), SUBMITTED);
    }

    @Test
    @DisplayName("EP-117 有效任务未全部完成前不返回评分和平均分")
    void progressHidesResultsUntilAllEffectiveAssignmentsSubmitted() {
        ReviewAssignmentDO submitted = assignment(1L, 101L, SUBMITTED);
        submitted.setTotalScore(new BigDecimal("90.00"));
        ReviewAssignmentDO pending = assignment(2L, 102L, PENDING);
        when(assignmentMapper.selectByEdition(EDITION)).thenReturn(List.of(submitted, pending));
        when(submissionMapper.selectBatchIds(any())).thenReturn(List.of(submission()));

        var result = service.reviewProgress(EDITION, null, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.effectiveAssignmentCount()).isEqualTo(2);
            assertThat(item.submittedCount()).isEqualTo(1);
            assertThat(item.resultsReleased()).isFalse();
            assertThat(item.averageScore()).isNull();
            assertThat(item.assignmentResults()).isNull();
        });
    }

    @Test
    @DisplayName("EP-117 CANCELLED 不计入分母并释放有效任务平均分")
    void progressExcludesCancelledFromAverage() {
        ReviewAssignmentDO first = assignment(1L, 101L, SUBMITTED);
        first.setTotalScore(new BigDecimal("90.00"));
        ReviewAssignmentDO second = assignment(2L, 102L, SUBMITTED);
        second.setTotalScore(new BigDecimal("80.00"));
        ReviewAssignmentDO cancelled = assignment(3L, 103L, CANCELLED);
        when(assignmentMapper.selectByEdition(EDITION)).thenReturn(
                List.of(first, second, cancelled));
        when(submissionMapper.selectBatchIds(any())).thenReturn(List.of(submission()));
        when(scoreMapper.selectActiveByAssignmentId(1L))
                .thenReturn(List.of(score(RUBRIC, "90.00", "100.00")));
        when(scoreMapper.selectActiveByAssignmentId(2L))
                .thenReturn(List.of(score(RUBRIC, "80.00", "100.00")));

        var result = service.reviewProgress(EDITION, null, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.effectiveAssignmentCount()).isEqualTo(2);
            assertThat(item.cancelledCount()).isEqualTo(1);
            assertThat(item.resultsReleased()).isTrue();
            assertThat(item.averageScore()).isEqualTo("85.00");
            assertThat(item.assignmentResults()).hasSize(2);
        });
    }

    @Test
    @DisplayName("EP-117 1 名提交 + 1 名取消时不释放结果")
    void progressDoesNotReleaseSingleEffectiveAssignment() {
        ReviewAssignmentDO submitted = assignment(1L, 101L, SUBMITTED);
        submitted.setTotalScore(new BigDecimal("90.00"));
        ReviewAssignmentDO cancelled = assignment(2L, 102L, CANCELLED);
        when(assignmentMapper.selectByEdition(EDITION)).thenReturn(List.of(submitted, cancelled));
        when(submissionMapper.selectBatchIds(any())).thenReturn(List.of(submission()));

        var item = service.reviewProgress(EDITION, null, 1, 20).items().get(0);

        assertThat(item.effectiveAssignmentCount()).isEqualTo(1);
        assertThat(item.resultsReleased()).isFalse();
        assertThat(item.averageScore()).isNull();
        assertThat(item.assignmentResults()).isNull();
    }

    @Test
    @DisplayName("EP-117 3 名有效评委全部确认时释放结果")
    void progressReleasesThreeCompletedAssignments() {
        ReviewAssignmentDO first = assignment(1L, 101L, SUBMITTED);
        first.setTotalScore(new BigDecimal("90.00"));
        ReviewAssignmentDO second = assignment(2L, 102L, SUBMITTED);
        second.setTotalScore(new BigDecimal("80.00"));
        ReviewAssignmentDO third = assignment(3L, 103L, SUBMITTED);
        third.setTotalScore(new BigDecimal("70.00"));
        when(assignmentMapper.selectByEdition(EDITION)).thenReturn(
                List.of(first, second, third));
        when(submissionMapper.selectBatchIds(any())).thenReturn(List.of(submission()));
        when(scoreMapper.selectActiveByAssignmentId(1L))
                .thenReturn(List.of(score(RUBRIC, "90.00", "100.00")));
        when(scoreMapper.selectActiveByAssignmentId(2L))
                .thenReturn(List.of(score(RUBRIC, "80.00", "100.00")));
        when(scoreMapper.selectActiveByAssignmentId(3L))
                .thenReturn(List.of(score(RUBRIC, "70.00", "100.00")));

        var item = service.reviewProgress(EDITION, null, 1, 20).items().get(0);

        assertThat(item.resultsReleased()).isTrue();
        assertThat(item.averageScore()).isEqualTo("80.00");
        assertThat(item.assignmentResults()).hasSize(3);
    }

    @Test
    @DisplayName("EP-117 4 名异常有效任务全部确认时仍不释放结果")
    void progressDoesNotReleaseFourEffectiveAssignments() {
        List<ReviewAssignmentDO> rows = new ArrayList<>();
        for (long id = 1; id <= 4; id++) {
            ReviewAssignmentDO row = assignment(id, 100L + id, SUBMITTED);
            row.setTotalScore(new BigDecimal("90.00"));
            rows.add(row);
        }
        when(assignmentMapper.selectByEdition(EDITION)).thenReturn(rows);
        when(submissionMapper.selectBatchIds(any())).thenReturn(List.of(submission()));

        var item = service.reviewProgress(EDITION, null, 1, 20).items().get(0);

        assertThat(item.effectiveAssignmentCount()).isEqualTo(4);
        assertThat(item.resultsReleased()).isFalse();
        assertThat(item.averageScore()).isNull();
        assertThat(item.assignmentResults()).isNull();
    }

    private ReviewManagementServiceImpl serviceWith(IdempotencyService idempotencyService) {
        return new ReviewManagementServiceImpl(
                rubricMapper,
                assignmentMapper,
                scoreMapper,
                reviewerMapper,
                configMapper,
                editionMapper,
                submissionMapper,
                submissionMaterialMapper,
                workFileMapper,
                fileMapper,
                authorizationService,
                snapshotService,
                currentUserProvider,
                idempotencyService,
                auditService,
                TestInfrastructure.transactionTemplate(),
                Clock.fixed(Instant.parse("2026-12-10T04:00:00Z"),
                        ZoneId.of("Asia/Shanghai"))
        );
    }

    private void stubAssignmentPrerequisites(
            List<ReviewAssignmentDO> existing,
            List<String> availableReviewerIds,
            LocalDateTime rubricFrozenAt
    ) {
        when(configMapper.selectByEditionIdForUpdate(EDITION))
                .thenReturn(config(7, rubricFrozenAt));
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION))
                .thenReturn(List.of(rubric(0)));
        when(submissionMapper.selectByIdForUpdate(SUBMISSION)).thenReturn(submission());
        when(assignmentMapper.selectBySubmissionForUpdate(SUBMISSION)).thenReturn(existing);
        lenient().when(reviewerMapper.selectAvailable(SUBMISSION, null, 1000))
                .thenReturn(availableReviewerIds.stream()
                        .map(id -> new AvailableReviewerRow(Long.valueOf(id), "评委" + id))
                        .toList());
        AtomicLong sequence = new AtomicLong(100L);
        lenient().when(assignmentMapper.insert(any(ReviewAssignmentDO.class))).thenAnswer(invocation -> {
            invocation.<ReviewAssignmentDO>getArgument(0)
                    .setId(sequence.getAndIncrement());
            return 1;
        });
    }

    private void stubScoreSave(
            ReviewRubricDO first, ReviewRubricDO second, List<ReviewScoreDO> existing) {
        when(assignmentMapper.selectById(1L)).thenReturn(assignment(1L, USER, PENDING));
        when(editionMapper.selectById(EDITION)).thenReturn(scoringEdition());
        when(configMapper.selectByEditionIdForUpdate(EDITION))
                .thenReturn(config(5, NOW.minusDays(1)));
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(
                second == null ? List.of(first) : List.of(first, second));
        when(submissionMapper.selectByIdForUpdate(SUBMISSION)).thenReturn(submission());
        when(assignmentMapper.selectByIdForUpdate(1L))
                .thenReturn(assignment(1L, USER, PENDING));
        when(scoreMapper.selectAllByAssignmentIdForUpdate(1L)).thenReturn(existing);
    }

    private void stubSubmitReview(
            ReviewRubricDO first, ReviewRubricDO second, List<ReviewScoreDO> scores) {
        when(assignmentMapper.selectById(1L)).thenReturn(assignment(1L, USER, IN_PROGRESS));
        when(editionMapper.selectById(EDITION)).thenReturn(scoringEdition());
        when(configMapper.selectByEditionIdForUpdate(EDITION))
                .thenReturn(config(5, NOW.minusDays(1)));
        when(rubricMapper.selectActiveByEditionForUpdate(EDITION)).thenReturn(
                List.of(first, second));
        when(submissionMapper.selectByIdForUpdate(SUBMISSION)).thenReturn(submission());
        when(assignmentMapper.selectByIdForUpdate(1L))
                .thenReturn(assignment(1L, USER, IN_PROGRESS));
        when(scoreMapper.selectActiveByAssignmentId(1L)).thenReturn(scores);
    }

    private ContestEditionDO scoringEdition() {
        ContestEditionDO edition = edition();
        edition.setReviewStart(NOW.minusHours(1));
        edition.setPublishStart(NOW.plusDays(1));
        return edition;
    }

    private WorkSubmissionMaterialDO material(Long id, String visibility) {
        WorkSubmissionMaterialDO material = new WorkSubmissionMaterialDO();
        material.setId(id);
        material.setSubmissionId(SUBMISSION);
        material.setMaterialNameSnapshot("盲评材料");
        material.setMaterialTypeSnapshot(id == 62L ? "URL" : "FILE");
        material.setMaterialModeSnapshot("REQUIRED");
        material.setVisibilitySnapshot(visibility);
        material.setSortNoSnapshot(1);
        material.setUrlValue(id == 62L ? "https://hidden.example" : null);
        material.setDeleted(0);
        return material;
    }

    private ReviewScoreDO score(Long rubricId, String value, String weight) {
        ReviewScoreDO score = new ReviewScoreDO();
        score.setAssignmentId(1L);
        score.setRubricId(rubricId);
        score.setDimensionName(String.valueOf(rubricId));
        score.setWeight(new BigDecimal(weight));
        score.setScore(new BigDecimal(value));
        score.setDeleted(0);
        score.setVersion(0);
        return score;
    }

    private ReviewDtos.ScoreItem scoreItem(String rubricId, String value, String comment) {
        ReviewDtos.ScoreItem item = new ReviewDtos.ScoreItem();
        item.setRubricId(rubricId);
        item.setScore(new BigDecimal(value));
        item.setComment(comment);
        return item;
    }

    private ReviewDtos.ScoreSaveRequest scoreRequest(
            int version, ReviewDtos.ScoreItem... items) {
        ReviewDtos.ScoreSaveRequest request = new ReviewDtos.ScoreSaveRequest();
        request.setVersion(version);
        request.setScores(List.of(items));
        return request;
    }

    private ReviewDtos.RubricCreateRequest rubricCreateRequest(String name, String weight) {
        ReviewDtos.RubricCreateRequest request = new ReviewDtos.RubricCreateRequest();
        request.setDimensionName(name);
        request.setWeight(weight);
        request.setSortNo(1);
        return request;
    }

    private ReviewDtos.AssignmentCreateRequest assignmentRequest(
            String submission,
            String... reviewers
    ) {
        ReviewDtos.AssignmentCreateRequest request = new ReviewDtos.AssignmentCreateRequest();
        request.setEditionId(String.valueOf(EDITION));
        request.setItems(List.of(assignmentItem(submission, reviewers)));
        return request;
    }

    private ReviewDtos.AssignmentItem assignmentItem(String submission, String... reviewers) {
        ReviewDtos.AssignmentItem item = new ReviewDtos.AssignmentItem();
        item.setSubmissionId(submission);
        item.setReviewerIds(List.of(reviewers));
        return item;
    }

    private List<String> reviewerIds(int start, int count) {
        List<String> values = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            values.add(String.valueOf(start + index));
        }
        return values;
    }

    private ContestEditionDO edition() {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION);
        edition.setWorkDeadline(LocalDateTime.of(2026, 12, 10, 10, 0));
        edition.setReviewStart(LocalDateTime.of(2026, 12, 11, 10, 0));
        edition.setPublishStart(LocalDateTime.of(2026, 12, 20, 10, 0));
        return edition;
    }

    private WorkSubmissionDO submission() {
        WorkSubmissionDO submission = new WorkSubmissionDO();
        submission.setId(SUBMISSION);
        submission.setEditionId(EDITION);
        submission.setStatus(1);
        submission.setVersionNo(1);
        submission.setWorkTitle("测试作品");
        submission.setTrackNameSnapshot("校赛赛道");
        submission.setDeleted(0);
        return submission;
    }

    private EditionWorkConfigDO config(int version, LocalDateTime frozenAt) {
        EditionWorkConfigDO config = new EditionWorkConfigDO();
        config.setId(CONFIG);
        config.setEditionId(EDITION);
        config.setRubricVersion(version);
        config.setRubricFrozenAt(frozenAt);
        return config;
    }

    private ReviewRubricDO rubric(int version) {
        ReviewRubricDO rubric = new ReviewRubricDO();
        rubric.setId(RUBRIC);
        rubric.setEditionId(EDITION);
        rubric.setDimensionName("论文");
        rubric.setWeight(new BigDecimal("100.00"));
        rubric.setSortNo(1);
        rubric.setScoreRange("0-100");
        rubric.setVersion(version);
        rubric.setDeleted(0);
        return rubric;
    }

    private ReviewAssignmentDO assignment(long id, long reviewerId, int status) {
        ReviewAssignmentDO assignment = new ReviewAssignmentDO();
        assignment.setId(id);
        assignment.setEditionId(EDITION);
        assignment.setSubmissionId(SUBMISSION);
        assignment.setReviewerId(reviewerId);
        assignment.setStatus(status);
        assignment.setVersion(0);
        assignment.setDeleted(0);
        assignment.setCreatedAt(NOW.minusHours(id));
        assignment.setUpdatedAt(NOW.minusHours(id));
        return assignment;
    }

    private AuthorizationSnapshot snapshot(String role) {
        return new AuthorizationSnapshot(
                USER,
                "tester",
                1,
                Set.of(role),
                Set.of("review:assignment:list", "review:rubric:list"),
                Set.of("ASSIGNED")
        );
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<AbstractWrapper> wrapperCaptor() {
        return ArgumentCaptor.forClass(AbstractWrapper.class);
    }

    private ArgumentCaptor<AbstractWrapper> assignmentWrapperCaptor() {
        return ArgumentCaptor.forClass(AbstractWrapper.class);
    }

    private static final class StrictIdempotencyService implements IdempotencyService {
        private final Map<String, Object> fingerprints = new HashMap<>();
        private final Map<String, Object> results = new HashMap<>();

        @Override
        public <T> T execute(
                IdempotencyScope scope,
                String operation,
                String idempotencyKey,
                Object request,
                Duration ttl,
                Class<T> resultType,
                Supplier<T> action
        ) {
            String key = scope.principalId() + ":" + operation + ":" + idempotencyKey;
            Object existing = fingerprints.putIfAbsent(key, request);
            if (existing != null) {
                if (!Objects.equals(existing, request)) {
                    throw new BizException(
                            ErrorCode.IDEMPOTENCY_CONFLICT.getCode(),
                            ErrorCode.IDEMPOTENCY_CONFLICT.getMessage()
                    );
                }
                return resultType.cast(results.get(key));
            }
            T result = action.get();
            results.put(key, result);
            return result;
        }
    }
}

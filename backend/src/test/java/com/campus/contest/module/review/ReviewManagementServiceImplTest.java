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
import com.campus.contest.module.review.mapper.AvailableReviewerMapper;
import com.campus.contest.module.review.mapper.AvailableReviewerRow;
import com.campus.contest.module.review.mapper.ReviewAssignmentMapper;
import com.campus.contest.module.review.mapper.ReviewRubricMapper;
import com.campus.contest.module.review.service.impl.ReviewManagementServiceImpl;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import com.campus.contest.module.work.mapper.EditionWorkConfigMapper;
import com.campus.contest.module.work.mapper.WorkSubmissionMapper;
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
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);

    @Mock private ReviewRubricMapper rubricMapper;
    @Mock private ReviewAssignmentMapper assignmentMapper;
    @Mock private AvailableReviewerMapper reviewerMapper;
    @Mock private EditionWorkConfigMapper configMapper;
    @Mock private ContestEditionMapper editionMapper;
    @Mock private WorkSubmissionMapper submissionMapper;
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
        TableInfoHelper.initTableInfo(assistant, EditionWorkConfigDO.class);
        service = serviceWith(TestInfrastructure.passthroughIdempotencyService());
        lenient().when(currentUserProvider.requireUserId()).thenReturn(USER);
        lenient().when(editionMapper.selectById(EDITION)).thenReturn(edition());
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

        ReviewDtos.RubricCreateRequest request = rubricCreateRequest("论文质量", "100.00");
        var result = service.createRubric(EDITION, request, "create-rubric");

        assertThat(result.version()).isZero();
        assertThat(result.rubricVersion()).isEqualTo(5);
        verify(auditService).record(eq(USER), eq("REVIEW_RUBRIC_CREATE"), any());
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

        var result = service.listAssignments(null, null, null, 1, 20, null);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement()
                .satisfies(item -> assertThat(item.reviewerId()).isEqualTo(String.valueOf(USER)));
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

    private ReviewManagementServiceImpl serviceWith(IdempotencyService idempotencyService) {
        return new ReviewManagementServiceImpl(
                rubricMapper,
                assignmentMapper,
                reviewerMapper,
                configMapper,
                editionMapper,
                submissionMapper,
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
                Set.of("review:assignment:list"),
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

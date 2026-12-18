package com.campus.contest.module.review;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.mapper.ReviewRankingMapper;
import com.campus.contest.module.review.mapper.ReviewRankingRow;
import com.campus.contest.module.review.mapper.ReviewRankingSchoolRow;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingExcelService;
import com.campus.contest.module.review.service.impl.ReviewRankingServiceImpl;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.team.support.model.RegistrationMemberSnapshot;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReviewRankingServiceImplTest {

    private static final long EDITION_ID = 30L;
    private static final long USER_ID = 7L;
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-16T02:00:00Z");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW =
            LocalDateTime.ofInstant(FIXED_INSTANT, BUSINESS_ZONE);
    private static final String EDITION_NAME = "2026年四川省统计建模省赛";

    @Mock private ReviewRankingMapper rankingMapper;
    @Mock private ContestEditionMapper editionMapper;
    @Mock private ContestAuthorizationService authorizationService;
    @Mock private ContestAuditService auditService;
    @Mock private CurrentUserProvider currentUserProvider;
    @Mock private ReviewRankingExcelService excelService;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @ParameterizedTest
    @MethodSource("publishWindows")
    @DisplayName("publish_start 为空或晚于当前时间返回 409；等于当前时间和归档届次允许访问")
    void publishStartControlsAvailability(
            LocalDateTime publishStart, int editionStatus, boolean allowed) {
        ContestEditionDO edition = edition(publishStart, editionStatus);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        if (allowed) {
            when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(List.of());
        }

        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());
        if (allowed) {
            ReviewVos.ReviewRankingVO result = service.ranking(EDITION_ID, null);
            assertThat(result.items()).isEmpty();
            assertThat(result.completedCount()).isZero();
            assertThat(result.exportCount()).isZero();
            verify(authorizationService).requireContestEventManageable(edition);
        } else {
            assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
            verify(rankingMapper, never()).selectCandidates(anyLong());
        }
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("top_n 省略、空字符串、空白和大于总数时返回全部，正整数按排序后截取")
    void topNHandling() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        rows.addAll(completed(2L, "2队", NOW.minusMinutes(1), "80.00", "70.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        for (String raw : new String[]{null, "", "   ", "10", "10000"}) {
            ReviewVos.ReviewRankingVO all = service.ranking(EDITION_ID, raw);
            assertThat(all.items()).hasSize(2);
            assertThat(all.completedCount()).isEqualTo(2);
            assertThat(all.exportCount()).isEqualTo(2);
        }
        ReviewVos.ReviewRankingVO topOne = service.ranking(EDITION_ID, "1");
        assertThat(topOne.items()).hasSize(1);
        assertThat(topOne.completedCount()).isEqualTo(2);
        assertThat(topOne.exportCount()).isEqualTo(1);
        verifyNoInteractions(auditService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0", "-1", "+1", "1.5", "abc", "1 2", "10001", "2147483648", "999999999999999999999"
    })
    @DisplayName("top_n 非正整数、带符号、小数、字母、超过 10000 或溢出返回 400")
    void invalidTopNReturnsInvalidParam(String raw) {
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertBiz(() -> service.ranking(EDITION_ID, raw), ErrorCode.INVALID_PARAM);
        assertBiz(() -> service.export(EDITION_ID, raw), ErrorCode.INVALID_PARAM);
        verifyNoInteractions(
                editionMapper, rankingMapper, auditService, excelService);
    }

    @Test
    @DisplayName("top_n 超过 10000 时返回 400 并提示上限，不查询数据库")
    void topNOverUpperBoundExplainsLimit() {
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertThatThrownBy(() -> service.ranking(EDITION_ID, "10001"))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode());
                    assertThat(error.getMessage()).contains("10000");
                });
        verifyNoInteractions(editionMapper, rankingMapper, auditService, excelService);
    }

    @Test
    @DisplayName("只保留 2～3 个有效任务全部确认的作品，未完成作品的脏数据和 4 个有效任务不阻断")
    void completionRulesIgnoreIncompleteDirtyData() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String members = members(1L, "张三");
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        rows.add(row(2L, "2队", members, NOW.minusMinutes(3), 21, 3, "70.00"));
        rows.add(row(2L, "2队", members, NOW.minusMinutes(3), 22, 3, "80.00"));
        rows.add(row(2L, "2队", members, NOW.minusMinutes(3), 23, 3, "90.00"));
        rows.add(row(3L, "3队", members, null, 31, 3, null));
        rows.add(row(4L, "4队", members, NOW.minusMinutes(4), 41, 3, "90.00"));
        rows.add(row(4L, "4队", members, NOW.minusMinutes(4), 42, 2, null));
        for (int assignment = 0; assignment < 4; assignment++) {
            rows.add(row(5L, "5队", members, NOW.minusMinutes(5),
                    51 + assignment, 3, null));
        }
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        ReviewVos.ReviewRankingVO result = service.ranking(EDITION_ID, null);

        assertThat(result.completedCount()).isEqualTo(2);
        assertThat(result.exportCount()).isEqualTo(2);
        assertThat(result.items()).extracting(ReviewVos.ReviewRankingItemVO::submissionId)
                .containsExactly("1", "2");
        assertThat(result.items()).extracting(ReviewVos.ReviewRankingItemVO::averageScore)
                .containsExactly("85.00", "80.00");
    }

    @ParameterizedTest
    @MethodSource("invalidScores")
    @DisplayName("已完成作品总分空、负数或超过 100 返回 409")
    void invalidCompletedScoreConflicts(String score) {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String members = members(1L, "张三");
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(List.of(
                row(1L, "1队", members, NOW.minusMinutes(2), 11, 3, score),
                row(1L, "1队", members, NOW.minusMinutes(2), 12, 3, "80.00")
        ));
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
        verify(rankingMapper, never()).selectSchools(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("已完成作品缺少 submit_time 返回 409，未完成作品不受影响")
    void missingSubmitTimeConflicts() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String members = members(1L, "张三");
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(List.of(
                row(1L, "1队", members, null, 11, 3, "90.00"),
                row(1L, "1队", members, null, 12, 3, "80.00")
        ));
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
    }

    @Test
    @DisplayName("平均分 HALF_UP 两位小数，按显示分、提交时间和作品 ID 固定排序")
    void roundsAndSortsByRoundedScoreThenTimeThenId() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String members = members(1L, "张三");
        LocalDateTime sameTime = NOW.minusMinutes(2);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.add(row(100L, "100队", members, sameTime, 101, 3, "91.00"));
        rows.add(row(100L, "100队", members, sameTime, 102, 3, "91.00"));
        rows.add(row(200L, "200队", members, sameTime, 201, 3, "90.00"));
        rows.add(row(200L, "200队", members, sameTime, 202, 3, "90.01"));
        rows.add(row(300L, "300队", members, sameTime, 301, 3, "90.01"));
        rows.add(row(300L, "300队", members, sameTime, 302, 3, "90.01"));
        rows.add(row(400L, "400队", members, sameTime.plusMinutes(1), 401, 3, "90.00"));
        rows.add(row(400L, "400队", members, sameTime.plusMinutes(1), 402, 3, "90.01"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        ReviewVos.ReviewRankingVO result = service.ranking(EDITION_ID, null);

        assertThat(result.items()).extracting(ReviewVos.ReviewRankingItemVO::submissionId)
                .containsExactly("100", "200", "300", "400");
        assertThat(result.items()).extracting(ReviewVos.ReviewRankingItemVO::averageScore)
                .containsExactly("91.00", "90.01", "90.01", "90.01");
    }

    @Test
    @DisplayName("先排名截取 top_n 再校验成员和学校，completed_count 保持全部完成数")
    void validatesMembersAndSchoolsOnlyForSelectedItems() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String validMembers = members(1L, "张三");
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completedWithScores(1L, "1队", NOW.minusMinutes(3), "50.00", "50.00"));
        rows.addAll(completedWithScores(2L, "2队", NOW.minusMinutes(2), "45.00", "45.00"));
        rows.add(row(3L, "3队", "{broken", NOW.minusMinutes(1),
                415, 3, "40.00"));
        rows.add(row(3L, "3队", "{broken", NOW.minusMinutes(1),
                416, 3, "40.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        ReviewVos.ReviewRankingVO topTwo = service.ranking(EDITION_ID, "2");
        assertThat(topTwo.items()).hasSize(2);
        assertThat(topTwo.completedCount()).isEqualTo(3);
        assertThat(topTwo.exportCount()).isEqualTo(2);

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
    }

    @Test
    @DisplayName("成员保持快照原顺序，队伍名称取查询时的 team_name")
    void membersKeepSnapshotOrderAndUseCurrentTeamName() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String snapshot = objectMapperWrite(List.of(
                new RegistrationMemberSnapshot(null, null, "张三", 1L, null, true),
                new RegistrationMemberSnapshot(null, null, "李四", 1L, null, true),
                new RegistrationMemberSnapshot(null, null, "王五", 1L, null, false)
        ));
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.add(row(1L, "查询时的当前队名", snapshot, NOW.minusMinutes(2),
                11, 3, "90.00"));
        rows.add(row(1L, "查询时的当前队名", snapshot, NOW.minusMinutes(2),
                12, 3, "90.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        ReviewVos.ReviewRankingVO result = service.ranking(EDITION_ID, null);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.teamName()).isEqualTo("查询时的当前队名");
            assertThat(item.memberNames()).containsExactly("张三", "李四", "王五");
            assertThat(item.schoolName()).isEqualTo("四川演示学校");
        });
    }

    @ParameterizedTest
    @MethodSource("invalidMemberSnapshots")
    @DisplayName("入选条目成员快照为空、无法解析、首项非队长、姓名为空或缺学校返回 409")
    void invalidSelectedMemberSnapshotConflicts(String snapshot) {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.add(row(1L, "1队", snapshot, NOW.minusMinutes(2), 11, 3, "90.00"));
        rows.add(row(1L, "1队", snapshot, NOW.minusMinutes(2), 12, 3, "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
        verify(rankingMapper, never()).selectSchools(any());
    }

    @Test
    @DisplayName("入选条目学校组织缺失或名称为空返回 409")
    void missingSchoolNameConflicts() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        String members = members(1L, "张三");
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.add(row(1L, "1队", members, NOW.minusMinutes(2), 11, 3, "90.00"));
        rows.add(row(1L, "1队", members, NOW.minusMinutes(2), 12, 3, "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        when(rankingMapper.selectSchools(any()))
                .thenReturn(List.of())
                .thenReturn(List.of(school(1L, "   ")));
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);
    }

    @Test
    @DisplayName("届次不存在返回 404，数据范围校验失败返回 403 且不读取排名")
    void editionAndScopeFailures() {
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        when(editionMapper.selectById(EDITION_ID)).thenReturn(null);
        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.RESOURCE_NOT_FOUND);
        verifyNoInteractions(rankingMapper);

        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        doThrow(new BizException(ErrorCode.DATA_FORBIDDEN.getCode(), "无权管理该赛事"))
                .when(authorizationService).requireContestEventManageable(edition);

        assertBiz(() -> service.ranking(EDITION_ID, null), ErrorCode.DATA_FORBIDDEN);
        verifyNoInteractions(rankingMapper);
    }

    @Test
    @DisplayName("EP-121 使用与 EP-120 相同排序结果，同事务生成文件并写最小化成功审计")
    void exportUsesSameResultAndWritesMinimalAudit() throws Exception {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        ReviewRankingExportFile expectedFile =
                new ReviewRankingExportFile("safe.xlsx", new byte[]{1, 2, 3});
        when(excelService.generate(eq(EDITION_NAME), eq(1), any())).thenReturn(expectedFile);
        TrackingTransactionManager transactionManager = new TrackingTransactionManager();
        ReviewRankingServiceImpl service = service(transactionManager);

        ReviewRankingExportFile actual = service.export(EDITION_ID, " 1 ");

        assertThat(actual).isSameAs(expectedFile);
        assertThat(transactionManager.commits).isEqualTo(1);
        assertThat(transactionManager.rollbacks).isZero();
        ArgumentCaptor<List<ReviewVos.ReviewRankingItemVO>> itemsCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(excelService).generate(eq(EDITION_NAME), eq(1), itemsCaptor.capture());
        assertThat(itemsCaptor.getValue()).singleElement().satisfies(item -> {
            assertThat(item.submissionId()).isEqualTo("1");
            assertThat(item.teamName()).isEqualTo("1队");
            assertThat(item.schoolName()).isEqualTo("四川演示学校");
            assertThat(item.averageScore()).isEqualTo("85.00");
        });

        ArgumentCaptor<Object> paramsCaptor = ArgumentCaptor.forClass(Object.class);
        verify(auditService).record(
                eq(USER_ID), eq("REVIEW_RANKING_EXPORT"), paramsCaptor.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> params = (Map<String, Object>) paramsCaptor.getValue();
        assertThat(params).containsOnlyKeys(
                "edition_id", "top_n", "export_count", "result");
        assertThat(params.get("edition_id")).isEqualTo(EDITION_ID);
        assertThat(params.get("top_n")).isEqualTo(1);
        assertThat(params.get("export_count")).isEqualTo(1L);
        assertThat(params.get("result")).isEqualTo("SUCCESS");
        assertThat(objectMapper.writeValueAsString(params)).doesNotContain("张三");
    }

    @Test
    @DisplayName("EP-121 省略或空白 top_n 在审计中规范化为空")
    void exportNormalizesBlankTopNForAudit() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(excelService.generate(eq(EDITION_NAME), isNull(), any()))
                .thenReturn(new ReviewRankingExportFile("all.xlsx", new byte[]{1}));
        ReviewRankingServiceImpl service = service(TestInfrastructure.noopTransactionManager());

        service.export(EDITION_ID, "   ");

        ArgumentCaptor<Object> paramsCaptor = ArgumentCaptor.forClass(Object.class);
        verify(auditService).record(
                eq(USER_ID), eq("REVIEW_RANKING_EXPORT"), paramsCaptor.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> params = (Map<String, Object>) paramsCaptor.getValue();
        assertThat(params.get("top_n")).isEqualTo("");
    }

    @Test
    @DisplayName("EP-121 无完成作品返回 409，不调用 Excel 和审计")
    void exportWithoutCompletedRowsConflictsBeforeExcel() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(List.of());
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        TrackingTransactionManager transactionManager = new TrackingTransactionManager();
        ReviewRankingServiceImpl service = service(transactionManager);

        assertBiz(() -> service.export(EDITION_ID, null), ErrorCode.BUSINESS_CONFLICT);

        verify(excelService, never()).generate(any(), any(), any());
        verifyNoInteractions(auditService);
        assertThat(transactionManager.commits).isZero();
        assertThat(transactionManager.rollbacks).isEqualTo(1);
    }

    @Test
    @DisplayName("Excel 生成失败时不写成功审计并回滚事务")
    void excelFailureRollsBackWithoutAudit() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(excelService.generate(eq(EDITION_NAME), isNull(), any()))
                .thenThrow(new IllegalStateException("excel failure"));
        TrackingTransactionManager transactionManager = new TrackingTransactionManager();
        ReviewRankingServiceImpl service = service(transactionManager);

        assertThatThrownBy(() -> service.export(EDITION_ID, null))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(auditService);
        assertThat(transactionManager.commits).isZero();
        assertThat(transactionManager.rollbacks).isEqualTo(1);
    }

    @Test
    @DisplayName("审计写入失败不回传文件并回滚事务")
    void auditFailureRollsBackAndNeverReturnsFile() {
        ContestEditionDO edition = edition(NOW.minusDays(1), 1);
        when(editionMapper.selectById(EDITION_ID)).thenReturn(edition);
        List<ReviewRankingRow> rows = new ArrayList<>();
        rows.addAll(completed(1L, "1队", NOW.minusMinutes(2), "90.00", "80.00"));
        when(rankingMapper.selectCandidates(EDITION_ID)).thenReturn(rows);
        stubSchool(1L, "四川演示学校");
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(excelService.generate(eq(EDITION_NAME), isNull(), any()))
                .thenReturn(new ReviewRankingExportFile("x.xlsx", new byte[]{1}));
        doThrow(new IllegalStateException("audit failure"))
                .when(auditService).record(eq(USER_ID), eq("REVIEW_RANKING_EXPORT"), any());
        TrackingTransactionManager transactionManager = new TrackingTransactionManager();
        ReviewRankingServiceImpl service = service(transactionManager);

        assertThatThrownBy(() -> service.export(EDITION_ID, null))
                .isInstanceOf(IllegalStateException.class);

        assertThat(transactionManager.commits).isZero();
        assertThat(transactionManager.rollbacks).isEqualTo(1);
    }

    private ReviewRankingServiceImpl service(PlatformTransactionManager transactionManager) {
        return new ReviewRankingServiceImpl(
                rankingMapper,
                editionMapper,
                authorizationService,
                auditService,
                currentUserProvider,
                excelService,
                objectMapper,
                new TransactionTemplate(transactionManager),
                Clock.fixed(FIXED_INSTANT, BUSINESS_ZONE)
        );
    }

    private ContestEditionDO edition(LocalDateTime publishStart, int status) {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION_ID);
        edition.setEditionName(EDITION_NAME);
        edition.setPublishStart(publishStart);
        edition.setStatus(status);
        return edition;
    }

    private void stubSchool(long schoolId, String schoolName) {
        when(rankingMapper.selectSchools(any()))
                .thenReturn(List.of(school(schoolId, schoolName)));
    }

    private ReviewRankingSchoolRow school(long id, String name) {
        return new ReviewRankingSchoolRow(id, name);
    }

    private List<ReviewRankingRow> completed(
            long submissionId, String teamName, LocalDateTime submitTime,
            String firstScore, String secondScore) {
        return completedWithScores(
                submissionId, teamName, submitTime, firstScore, secondScore);
    }

    private List<ReviewRankingRow> completedWithScores(
            long submissionId, String teamName, LocalDateTime submitTime,
            String firstScore, String secondScore) {
        String members = members(1L, "张三");
        return List.of(
                row(submissionId, teamName, members, submitTime,
                        submissionId * 10 + 1, 3, firstScore),
                row(submissionId, teamName, members, submitTime,
                        submissionId * 10 + 2, 3, secondScore)
        );
    }

    private ReviewRankingRow row(
            long submissionId, String teamName, String members, LocalDateTime submitTime,
            long assignmentId, int status, String score) {
        return new ReviewRankingRow(
                submissionId,
                submissionId + 1_000,
                teamName,
                members,
                submitTime,
                assignmentId,
                status,
                score == null ? null : new BigDecimal(score)
        );
    }

    private String members(long schoolId, String... names) {
        List<RegistrationMemberSnapshot> members = new ArrayList<>();
        for (int index = 0; index < names.length; index++) {
            members.add(new RegistrationMemberSnapshot(
                    null, null, names[index], schoolId, null, index == 0));
        }
        return objectMapperWrite(members);
    }

    private String objectMapperWrite(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Stream<Arguments> publishWindows() {
        return Stream.of(
                Arguments.of(null, 1, false),
                Arguments.of(NOW.plusMinutes(1), 1, false),
                Arguments.of(NOW, 1, true),
                Arguments.of(NOW.minusDays(1), 5, true)
        );
    }

    private static Stream<String> invalidScores() {
        return Stream.of(null, "-0.01", "100.01");
    }

    private static Stream<String> invalidMemberSnapshots() {
        return Stream.of(
                "",
                "{broken",
                "[]",
                "[{\"member_name\":\"张三\",\"school_id\":1,\"is_leader\":false}]",
                "[{\"member_name\":\" \",\"school_id\":1,\"is_leader\":true}]",
                "[{\"member_name\":\"张三\",\"is_leader\":true}]"
        );
    }

    private void assertBiz(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BizException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(code.getCode()));
    }

    private static final class TrackingTransactionManager
            extends AbstractPlatformTransactionManager {

        private int commits;
        private int rollbacks;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }
    }
}

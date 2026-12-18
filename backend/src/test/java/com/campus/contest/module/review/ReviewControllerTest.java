package com.campus.contest.module.review;

import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.module.review.controller.ReviewController;
import com.campus.contest.module.review.service.ReviewManagementService;
import com.campus.contest.module.review.vo.ReviewVos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ReviewControllerTest {

    @Mock
    private ReviewManagementService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders
                .standaloneSetup(new ReviewController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    @DisplayName("EP-056 items 中 null 项由 Bean Validation 返回 400")
    void nullAssignmentItemReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/review-assignments")
                        .header("Idempotency-Key", "null-item")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "edition_id": "30",
                                  "items": [null]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verify(service, never()).assign(any(), any());
    }

    @Test
    @DisplayName("EP-056 reviewer_ids 缺失由 Bean Validation 返回 400")
    void missingReviewerIdsReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/review-assignments")
                        .header("Idempotency-Key", "missing-reviewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "edition_id": "30",
                                  "items": [
                                    {
                                      "submission_id": "60"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verify(service, never()).assign(any(), any());
    }

    @Test
    @DisplayName("评分维度名称 64 字符可由 HTTP 接口成功提交")
    void rubricNameAllows64Characters() throws Exception {
        String name = "a".repeat(64);
        when(service.createRubric(eq(30L), any(), eq("rubric-64")))
                .thenReturn(new ReviewVos.RubricVersionVO("50", 0, 1));

        mockMvc.perform(post("/api/v1/editions/30/rubrics")
                        .header("Idempotency-Key", "rubric-64")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dimension_name": "%s", "weight": "100.00", "sort_no": 1}
                                """.formatted(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rubric_version").value(1));
    }

    @Test
    @DisplayName("评分维度名称 65 字符由 Bean Validation 返回 400")
    void rubricNameRejects65Characters() throws Exception {
        String name = "a".repeat(65);

        mockMvc.perform(post("/api/v1/editions/30/rubrics")
                        .header("Idempotency-Key", "rubric-65")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dimension_name": "%s", "weight": "100.00", "sort_no": 1}
                                """.formatted(name)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verify(service, never()).createRubric(eq(30L), any(), eq("rubric-65"));
    }

    @Test
    @DisplayName("EP-052 返回全局 rubric_version、冻结时间和维度列表")
    void rubricListReturnsConfigurationMetadata() throws Exception {
        when(service.listRubrics(30L)).thenReturn(new ReviewVos.RubricPageVO(
                4,
                null,
                List.of(new ReviewVos.RubricVO(
                        "50", "创新性", "100.00", "0-100", "说明", 1, 2
                ))
        ));

        mockMvc.perform(get("/api/v1/editions/30/rubrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rubric_version").value(4))
                .andExpect(jsonPath("$.data.rubric_frozen_at").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].id").value("50"))
                .andExpect(jsonPath("$.data.items[0].version").value(2));
    }

    @Test
    @DisplayName("EP-057 返回类型化盲评视图")
    void blindSubmissionUsesTypedResponse() throws Exception {
        when(service.blindSubmission(1L)).thenReturn(new ReviewVos.BlindSubmissionVO(
                "1", "PENDING", "60", 1, "作品", "说明",
                "赛道", "NO_TOPIC", null, null, null, null,
                null, null, null, null, null,
                List.of(), List.of(), List.of(), "0.00", null, 0,
                "竞赛", "届次", null, null, true, false
        ));

        mockMvc.perform(get("/api/v1/review-assignments/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignment_id").value("1"))
                .andExpect(jsonPath("$.data.submission_id").value("60"))
                .andExpect(jsonPath("$.data.contest_name").value("竞赛"))
                .andExpect(jsonPath("$.data.edition_name").value("届次"))
                .andExpect(jsonPath("$.data.can_score").value(true));
    }

    @Test
    @DisplayName("EP-058 支持空 scores 覆盖清空")
    void saveScoresAcceptsEmptyCoverage() throws Exception {
        when(service.saveScores(eq(1L), any(), eq("score-key")))
                .thenReturn(new ReviewVos.ScoreSaveVO(
                        "1", "0.00", "IN_PROGRESS", 1));

        mockMvc.perform(put("/api/v1/review-assignments/1/scores")
                        .header("Idempotency-Key", "score-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scores": [], "comment": null, "version": 0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
    }

    @Test
    @DisplayName("EP-059 提交评分使用 version 请求体")
    void submitReviewBindsVersion() throws Exception {
        when(service.submitReview(eq(1L), any(), eq("submit-key")))
                .thenReturn(new ReviewVos.ReviewSubmitVO("1", "SUBMITTED"));

        mockMvc.perform(post("/api/v1/review-assignments/1/submit")
                        .header("Idempotency-Key", "submit-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\": 3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        verify(service).submitReview(eq(1L), any(), eq("submit-key"));
    }

    @Test
    @DisplayName("EP-117 返回进度分页结构")
    void reviewProgressReturnsPage() throws Exception {
        when(service.reviewProgress(30L, null, 1, 20))
                .thenReturn(new ReviewVos.ReviewProgressPageVO(
                        List.of(), 0, 1, 20, false));

        mockMvc.perform(get("/api/v1/editions/30/review-progress"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.has_more").value(false));
    }
}

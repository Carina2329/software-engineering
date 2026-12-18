package com.campus.contest.module.review;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.module.review.controller.ReviewRankingController;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingService;
import com.campus.contest.module.review.vo.ReviewVos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ReviewRankingControllerTest {

    @Mock
    private ReviewRankingService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new ReviewRankingController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("EP-120 返回固定五列和计数，不泄露作品名、学号、账号或评委信息")
    void rankingReturnsMinimalFixedFields() throws Exception {
        when(service.ranking(30L, "2")).thenReturn(new ReviewVos.ReviewRankingVO(
                List.of(new ReviewVos.ReviewRankingItemVO(
                        1,
                        "9",
                        "四川演示学校",
                        "1队",
                        List.of("张三", "李四"),
                        "86.50"
                )),
                12,
                2
        ));

        mockMvc.perform(get("/api/v1/editions/30/review-ranking")
                        .param("top_n", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.completed_count").value(12))
                .andExpect(jsonPath("$.data.export_count").value(2))
                .andExpect(jsonPath("$.data.items[0].rank_no").value(1))
                .andExpect(jsonPath("$.data.items[0].submission_id").value("9"))
                .andExpect(jsonPath("$.data.items[0].school_name").value("四川演示学校"))
                .andExpect(jsonPath("$.data.items[0].team_name").value("1队"))
                .andExpect(jsonPath("$.data.items[0].member_names[0]").value("张三"))
                .andExpect(jsonPath("$.data.items[0].average_score").value("86.50"))
                .andExpect(jsonPath("$.data.items[0].work_title").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].student_no").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].username").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].reviewers").doesNotExist());
    }

    @Test
    @DisplayName("EP-120 原样传递省略、空字符串和空白 top_n，由服务统一规范化")
    void rankingForwardsOptionalTopN() throws Exception {
        ReviewVos.ReviewRankingVO empty = new ReviewVos.ReviewRankingVO(List.of(), 0, 0);
        when(service.ranking(30L, null)).thenReturn(empty);
        when(service.ranking(31L, "")).thenReturn(empty);
        when(service.ranking(32L, "   ")).thenReturn(empty);

        mockMvc.perform(get("/api/v1/editions/30/review-ranking"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/editions/31/review-ranking")
                        .param("top_n", ""))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/editions/32/review-ranking")
                        .param("top_n", "   "))
                .andExpect(status().isOk());

        verify(service).ranking(30L, null);
        verify(service).ranking(31L, "");
        verify(service).ranking(32L, "   ");
    }

    @Test
    @DisplayName("EP-120 无完成作品返回 200 与空列表零计数")
    void rankingReturnsEmptyResult() throws Exception {
        when(service.ranking(30L, null))
                .thenReturn(new ReviewVos.ReviewRankingVO(List.of(), 0, 0));

        mockMvc.perform(get("/api/v1/editions/30/review-ranking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.completed_count").value(0))
                .andExpect(jsonPath("$.data.export_count").value(0));
    }

    @Test
    @DisplayName("top_n 非法或超过 10000 由服务返回统一 400")
    void invalidTopNReturnsUnifiedBadRequest() throws Exception {
        when(service.ranking(30L, "0"))
                .thenThrow(new BizException(ErrorCode.INVALID_PARAM.getCode(), "top_n 必须为正整数"));
        when(service.ranking(30L, "10001"))
                .thenThrow(new BizException(ErrorCode.INVALID_PARAM.getCode(), "top_n 不能超过 10000"));

        mockMvc.perform(get("/api/v1/editions/30/review-ranking")
                        .param("top_n", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
        mockMvc.perform(get("/api/v1/editions/30/review-ranking")
                        .param("top_n", "10001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("top_n 不能超过 10000"));
    }

    @Test
    @DisplayName("EP-121 返回完整 xlsx 字节和编码后的安全文件名")
    void exportReturnsWorkbookResponse() throws Exception {
        byte[] bytes = "PK\u0003\u0004-test-workbook".getBytes(StandardCharsets.ISO_8859_1);
        String filename = "2026年四川省统计建模省赛-评审成绩排名-前20.xlsx";
        when(service.export(30L, "20"))
                .thenReturn(new ReviewRankingExportFile(filename, bytes));

        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8)
                .replace("+", "%20");
        mockMvc.perform(get("/api/v1/editions/30/review-ranking/export")
                        .param("top_n", "20"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        containsString("attachment; filename=\"review-ranking-30.xlsx\"; filename*=UTF-8''"
                                + encoded)))
                .andExpect(header().string("Content-Length", String.valueOf(bytes.length)))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(bytes));
    }

    @Test
    @DisplayName("EP-121 无完成作品返回 JSON 409，不伪装为文件")
    void exportWithoutCompletedTeamsReturnsJsonConflict() throws Exception {
        when(service.export(30L, null))
                .thenThrow(new BizException(
                        ErrorCode.BUSINESS_CONFLICT.getCode(), "暂无可导出的评审成绩"));

        mockMvc.perform(get("/api/v1/editions/30/review-ranking/export"))
                .andExpect(status().isConflict())
                .andExpect(header().string("Content-Type", containsString("application/json")))
                .andExpect(jsonPath("$.code").value(20001))
                .andExpect(jsonPath("$.message").value("暂无可导出的评审成绩"));
    }
}

package com.campus.contest.module.review;

import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.module.review.controller.ReviewController;
import com.campus.contest.module.review.service.ReviewManagementService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
}

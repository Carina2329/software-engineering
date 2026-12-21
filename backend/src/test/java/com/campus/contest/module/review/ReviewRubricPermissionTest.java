package com.campus.contest.module.review;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.module.review.controller.ReviewController;
import com.campus.contest.module.review.controller.support.ReviewAccessDeniedAdvice;
import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.service.ReviewManagementService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReviewRubricPermissionTest {

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mockMvc;
    private StubReviewManagementService service;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        service = context.getBean(StubReviewManagementService.class);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @Test
    @DisplayName("缺少 review:rubric:list 权限访问 EP-052 返回 403 + 30003")
    void missingRubricListPermissionReturnsForbidden() throws Exception {
        authenticate("REVIEWER", Set.of("review:assignment:view"), Set.of("ASSIGNED"));

        mockMvc.perform(get("/api/v1/editions/30/rubrics"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(
                        ErrorCode.FUNCTION_FORBIDDEN.getCode()
                ));

        assertThat(service.listRubricsCalls).isZero();
    }

    @Test
    @DisplayName("具备 review:rubric:list 权限访问 EP-052 仍返回 200")
    void rubricListPermissionStillReturnsOk() throws Exception {
        authenticate("ADMIN", Set.of("review:rubric:list"), Set.of("ALL"));

        mockMvc.perform(get("/api/v1/editions/30/rubrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray());

        assertThat(service.listRubricsCalls).isEqualTo(1);
    }

    private void authenticate(
            String role,
            Set<String> permissions,
            Set<String> scopes
    ) {
        AuthenticatedUser principal = new AuthenticatedUser(
                20L,
                "review-rubric-session",
                Set.of(role),
                permissions,
                scopes
        );
        Authentication authentication = new UsernamePasswordAuthenticationToken(
                principal, null, principal.authorities()
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        StubReviewManagementService reviewManagementService() {
            return new StubReviewManagementService();
        }

        @Bean
        ReviewController reviewController(StubReviewManagementService service) {
            return new ReviewController(service);
        }

        @Bean
        ReviewAccessDeniedAdvice reviewAccessDeniedAdvice() {
            return new ReviewAccessDeniedAdvice();
        }

        @Bean
        GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }
    }

    private static final class StubReviewManagementService
            implements ReviewManagementService {

        private int listRubricsCalls;

        @Override
        public ReviewVos.RubricPageVO listRubrics(Long editionId) {
            listRubricsCalls++;
            return new ReviewVos.RubricPageVO(0, null, List.of());
        }

        @Override
        public ReviewVos.RubricVersionVO createRubric(
                Long editionId,
                ReviewDtos.RubricCreateRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.RubricVersionVO updateRubric(
                Long rubricId,
                ReviewDtos.RubricUpdateRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.RubricDeleteVO deleteRubric(
                Long rubricId,
                Integer rubricVersion,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.AssignmentPageVO listAssignments(
                Long editionId,
                Long reviewerId,
                String status,
                int page,
                int size,
                String sort
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.AssignmentCreateVO assign(
                ReviewDtos.AssignmentCreateRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.AvailableReviewerPageVO availableReviewers(
                Long submissionId,
                String q,
                int size
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.CancelVO cancel(
                Long assignmentId,
                ReviewDtos.CancelRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.BlindSubmissionVO blindSubmission(Long assignmentId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.ScoreSaveVO saveScores(
                Long assignmentId,
                ReviewDtos.ScoreSaveRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.ReviewSubmitVO submitReview(
                Long assignmentId,
                ReviewDtos.ReviewSubmitRequest request,
                String key
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReviewVos.ReviewProgressPageVO reviewProgress(
                Long editionId,
                Long submissionId,
                int page,
                int size
        ) {
            throw new UnsupportedOperationException();
        }
    }
}
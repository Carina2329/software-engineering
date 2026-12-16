package com.campus.contest.module.review;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.trace.TraceIdFilter;
import com.campus.contest.config.CorsConfig;
import com.campus.contest.module.review.controller.ReviewRankingController;
import com.campus.contest.module.review.controller.support.ReviewRankingAccessDeniedAdvice;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.security.AuthSessionService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.JwtService;
import com.campus.contest.security.SecurityConfig;
import com.campus.contest.security.SecurityErrorWriter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest(classes = ReviewResultExportPermissionTest.TestApplication.class)
@AutoConfigureMockMvc
class ReviewResultExportPermissionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReviewRankingService service;

    @ParameterizedTest
    @MethodSource("nonAdminUsers")
    @DisplayName("学生、教师和评委缺少 review:result:view，访问两个接口均返回 403")
    void nonAdminRolesAreForbidden(
            String role, String existingPermission) throws Exception {
        Authentication authentication = authFor(
                20L, role, Set.of(existingPermission), Set.of("SELF"));

        for (String path : List.of(
                "/api/v1/editions/30/review-ranking",
                "/api/v1/editions/30/review-ranking/export")) {
            MvcResult result = mockMvc.perform(get(path)
                            .with(authentication(authentication)))
                    .andReturn();
            assertThat(result.getResponse().getStatus()).isEqualTo(403);
            JsonNode body = objectMapper.readTree(
                    result.getResponse().getContentAsString());
            assertThat(body.path("code").asInt())
                    .isEqualTo(ErrorCode.FUNCTION_FORBIDDEN.getCode());
        }
    }

    @Test
    @DisplayName("具备权限但无届次管理范围的管理员访问两个接口均返回 403")
    void outOfScopeAdminIsForbidden() throws Exception {
        Authentication authentication = authFor(
                30L, "ADMIN", Set.of("review:result:view"), Set.of("ORGANIZATION"));
        when(service.ranking(31L, null)).thenThrow(new BizException(
                ErrorCode.DATA_FORBIDDEN.getCode(), "无权管理该赛事"));
        when(service.export(32L, null)).thenThrow(new BizException(
                ErrorCode.DATA_FORBIDDEN.getCode(), "无权管理该赛事"));

        MvcResult ranking = mockMvc.perform(get("/api/v1/editions/31/review-ranking")
                        .with(authentication(authentication)))
                .andReturn();
        MvcResult export = mockMvc.perform(get("/api/v1/editions/32/review-ranking/export")
                        .with(authentication(authentication)))
                .andReturn();

        assertThat(ranking.getResponse().getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(ranking.getResponse().getContentAsString())
                .path("code").asInt()).isEqualTo(ErrorCode.DATA_FORBIDDEN.getCode());
        assertThat(export.getResponse().getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(export.getResponse().getContentAsString())
                .path("code").asInt()).isEqualTo(ErrorCode.DATA_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("有权限且有届次范围的管理员可预览和导出")
    void authorizedAdministratorCanAccessBothEndpoints() throws Exception {
        Authentication authentication = authFor(
                40L, "SCHOOL_ADMIN", Set.of("review:result:view"), Set.of("ORGANIZATION"));
        when(service.ranking(30L, null))
                .thenReturn(new ReviewVos.ReviewRankingVO(List.of(), 0, 0));
        when(service.export(eq(30L), any()))
                .thenReturn(new ReviewRankingExportFile("ranking.xlsx", new byte[]{'P', 'K'}));

        MvcResult ranking = mockMvc.perform(get("/api/v1/editions/30/review-ranking")
                        .with(authentication(authentication)))
                .andReturn();
        MvcResult export = mockMvc.perform(get("/api/v1/editions/30/review-ranking/export")
                        .with(authentication(authentication)))
                .andReturn();

        assertThat(ranking.getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper.readTree(ranking.getResponse().getContentAsString())
                .path("data").path("completed_count").asLong()).isZero();
        assertThat(export.getResponse().getStatus()).isEqualTo(200);
        assertThat(export.getResponse().getContentType()).isEqualTo(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        verify(service).ranking(30L, null);
        verify(service).export(eq(30L), any());
    }

    private Authentication authFor(
            long userId, String role, Set<String> permissions, Set<String> scopes) {
        AuthenticatedUser principal = new AuthenticatedUser(
                userId, "review-export-session-" + userId,
                Set.of(role), permissions, scopes);
        return new UsernamePasswordAuthenticationToken(
                principal, null, principal.authorities());
    }

    private static Stream<Arguments> nonAdminUsers() {
        return Stream.of(
                Arguments.of("STUDENT", "contest:read"),
                Arguments.of("TEACHER", "team:approve"),
                Arguments.of("REVIEWER", "review:assignment:view")
        );
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration"
    })
    @Import({
            ReviewRankingController.class,
            ReviewRankingAccessDeniedAdvice.class,
            SecurityConfig.class,
            SecurityErrorWriter.class,
            GlobalExceptionHandler.class,
            TraceIdFilter.class,
            CorsConfig.class
    })
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        ReviewRankingService reviewRankingService() {
            return org.mockito.Mockito.mock(ReviewRankingService.class);
        }

        @Bean
        JwtService jwtService() {
            return org.mockito.Mockito.mock(JwtService.class);
        }

        @Bean
        AuthSessionService authSessionService() {
            return org.mockito.Mockito.mock(AuthSessionService.class);
        }
    }
}

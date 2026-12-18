package com.campus.contest.module.ai.controller;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.config.CorsConfig;
import com.campus.contest.module.ai.controller.support.AiAccessDeniedAdvice;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.service.AiChatStreamService;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.trace.TraceIdFilter;
import com.campus.contest.security.AuthSessionService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.JwtService;
import com.campus.contest.security.SecurityConfig;
import com.campus.contest.security.SecurityCurrentUserProvider;
import com.campus.contest.security.SecurityErrorWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * AI 模块 HTTP 安全集成测试：未登录、普通用户、无权限用户对 SSE 与 EP-126 的行为。
 */
@SpringBootTest(classes = AiHttpSecurityTest.TestApplication.class)
@AutoConfigureMockMvc
class AiHttpSecurityTest {

    private static final String CHAT_BODY = """
            {"message":"报名截止时间","conversation_id":null,"edition_id":12,"team_id":null,"entry":"EDITION_DETAIL"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AiChatStreamService chatStreamService;

    @Autowired
    private AiCallLogMapper callLogMapper;

    @Test
    @DisplayName("未登录访问 SSE 返回 401 + 30001")
    void anonymousCannotOpenChatStream() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ai/chat")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHAT_BODY))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.UNAUTHENTICATED.getCode());
    }

    @Test
    @DisplayName("未登录访问 EP-126 返回 401 + 30001")
    void anonymousCannotReadTrace() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/ai/traces/trace-1")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.UNAUTHENTICATED.getCode());
    }

    @Test
    @DisplayName("普通学生可以使用 SSE，但访问 EP-126 返回 403 + 30003")
    void studentCanChatButCannotReadTrace() throws Exception {
        doAnswer(invocation -> {
            SseEmitter emitter = invocation.getArgument(1);
            emitter.complete();
            return null;
        }).when(chatStreamService).stream(any(), any());

        MvcResult chat = mockMvc.perform(post("/api/v1/ai/chat")
                        .with(authentication(studentAuth()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHAT_BODY))
                .andReturn();
        assertThat(chat.getResponse().getStatus()).isEqualTo(200);
        verify(chatStreamService).stream(any(), any());

        MvcResult trace = mockMvc.perform(get("/api/v1/ai/traces/trace-1")
                        .with(authentication(studentAuth())))
                .andReturn();
        assertThat(trace.getResponse().getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(
                trace.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.FUNCTION_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("有 ai:trace:read 的管理员可以查询 EP-126")
    void adminWithTracePermissionCanReadTrace() throws Exception {
        when(callLogMapper.selectOne(any())).thenReturn(null);

        MvcResult result = mockMvc.perform(get("/api/v1/ai/traces/trace-1")
                        .with(authentication(adminAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        assertThat(objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode());
        verify(callLogMapper).selectOne(any());
    }

    @Test
    @DisplayName("无 ai:trace:read 的教师访问 EP-126 返回 403 + 30003")
    void teacherWithoutTracePermissionCannotReadTrace() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/ai/traces/trace-1")
                        .with(authentication(teacherAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.FUNCTION_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("仅有 ai:trace:read 的学校管理员仍不能查询全平台 trace")
    void schoolAdminWithTracePermissionCannotReadTrace() throws Exception {
        Authentication auth = auth(4L, "session-school-admin", Set.of("SCHOOL_ADMIN"),
                Set.of("ai:trace:read"), Set.of("ORGANIZATION"));

        MvcResult result = mockMvc.perform(get("/api/v1/ai/traces/trace-1")
                        .with(authentication(auth)))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("code").asInt()).isEqualTo(ErrorCode.FUNCTION_FORBIDDEN.getCode());
    }

    private Authentication studentAuth() {
        return auth(2L, "session-student", Set.of("STUDENT"), Set.of("contest:read"), Set.of("SELF"));
    }

    private Authentication teacherAuth() {
        return auth(3L, "session-teacher", Set.of("TEACHER"), Set.of("contest:read"), Set.of("GUIDED"));
    }

    private Authentication adminAuth() {
        return auth(1L, "session-admin", Set.of("ADMIN"), Set.of("ai:trace:read"), Set.of("ALL"));
    }

    private Authentication auth(Long id, String sessionId, Set<String> roles,
                                Set<String> permissions, Set<String> scopes) {
        AuthenticatedUser principal = new AuthenticatedUser(id, sessionId, roles, permissions, scopes);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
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
            AiChatController.class,
            AiTraceController.class,
            AiAccessDeniedAdvice.class,
            SecurityConfig.class,
            SecurityCurrentUserProvider.class,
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
        AiChatStreamService chatStreamService() {
            return mock(AiChatStreamService.class);
        }

        @Bean
        AiCallLogMapper callLogMapper() {
            return mock(AiCallLogMapper.class);
        }

        @Bean
        JwtService jwtService() {
            return mock(JwtService.class);
        }

        @Bean
        AuthSessionService authSessionService() {
            return mock(AuthSessionService.class);
        }
    }
}

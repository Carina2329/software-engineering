package com.campus.contest.module.system;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.common.trace.TraceIdFilter;
import com.campus.contest.config.CorsConfig;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.controller.OperationLogController;
import com.campus.contest.module.system.controller.support.RbacAccessDeniedAdvice;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.impl.OperationLogQueryServiceImpl;
import com.campus.contest.security.AuthSessionService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.JwtService;
import com.campus.contest.security.SecurityConfig;
import com.campus.contest.security.SecurityErrorWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = OperationLogHttpAccessTest.TestApplication.class)
@AutoConfigureMockMvc
class OperationLogHttpAccessTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrganizationScopeService organizationScopeService;

    @Autowired
    private SysOperLogMapper operLogMapper;

    @BeforeEach
    void setUp() {
        reset(organizationScopeService, operLogMapper);
        when(organizationScopeService.loadCurrentRequired())
                .thenReturn(new EffectiveScope(false, Set.of(), Set.of(), Set.of()));
    }

    @Test
    void permissionWithoutGlobalScopeReturns403ForListAndDetail() throws Exception {
        Authentication auth = authWithPermission();

        mockMvc.perform(get("/api/v1/operation-logs").with(authentication(auth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.DATA_FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/v1/operation-logs/1").with(authentication(auth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.DATA_FORBIDDEN.getCode()));
        verifyNoInteractions(operLogMapper);
    }

    @Test
    void missingPermissionReturns403BeforeService() throws Exception {
        Authentication auth = authWithoutPermission();

        mockMvc.perform(get("/api/v1/operation-logs").with(authentication(auth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FUNCTION_FORBIDDEN.getCode()));
        mockMvc.perform(get("/api/v1/operation-logs/1").with(authentication(auth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FUNCTION_FORBIDDEN.getCode()));
        verifyNoInteractions(organizationScopeService, operLogMapper);
    }

    private Authentication authWithPermission() {
        AuthenticatedUser user = new AuthenticatedUser(
                21L,
                "session-21",
                Set.of("SCHOOL_ADMIN"),
                Set.of("system:log:list"),
                Set.of("ORGANIZATION")
        );
        return new UsernamePasswordAuthenticationToken(user, null, user.authorities());
    }

    private Authentication authWithoutPermission() {
        AuthenticatedUser user = new AuthenticatedUser(
                22L,
                "session-22",
                Set.of("STUDENT"),
                Set.of("file:download"),
                Set.of("SELF")
        );
        return new UsernamePasswordAuthenticationToken(user, null, user.authorities());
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
            SecurityConfig.class,
            SecurityErrorWriter.class,
            TraceIdFilter.class,
            CorsConfig.class,
            GlobalExceptionHandler.class,
            RbacAccessDeniedAdvice.class,
            OperationLogController.class,
            OperationLogQueryServiceImpl.class,
            LogSanitizer.class
    })
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        JwtService jwtService() {
            return mock(JwtService.class);
        }

        @Bean
        AuthSessionService authSessionService() {
            return mock(AuthSessionService.class);
        }

        @Bean
        OrganizationScopeService organizationScopeService() {
            return mock(OrganizationScopeService.class);
        }

        @Bean
        SysOperLogMapper sysOperLogMapper() {
            return mock(SysOperLogMapper.class);
        }

        @Bean
        Clock applicationClock() {
            return Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneId.of("UTC"));
        }
    }
}

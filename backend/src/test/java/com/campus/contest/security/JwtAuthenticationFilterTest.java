package com.campus.contest.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Bearer JWT 与 Redis 会话过滤器链路。
 *
 * <p>验证方式：JUnit 5 + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class JwtAuthenticationFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void malformedBearerWritesTokenErrorAndSkipsChain() throws Exception {
        JwtService jwtService = mock(JwtService.class);
        AuthSessionService sessionService = mock(AuthSessionService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                jwtService,
                sessionService,
                new SecurityErrorWriter(objectMapper, false)
        );
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Basic abc");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.path("code").asInt()).isEqualTo(ErrorCode.TOKEN_EXPIRED_OR_REVOKED.getCode());
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void redisDependencyFailureKeeps503AndLogsError() throws Exception {
        JwtService jwtService = mock(JwtService.class);
        AuthSessionService sessionService = mock(AuthSessionService.class);
        SecurityErrorWriter writer = new SecurityErrorWriter(objectMapper, false);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, sessionService, writer);
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer token-value");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(jwtService.decode("token-value")).thenReturn(Jwt.withTokenValue("token-value")
                .header("alg", "none")
                .subject("7")
                .claim("sid", "session-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build());
        when(sessionService.find("session-1")).thenThrow(new BizException(
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                "Redis 不可用"
        ));
        Logger logger = (Logger) LoggerFactory.getLogger(SecurityErrorWriter.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            filter.doFilter(request, response, chain);
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(objectMapper.readTree(response.getContentAsString()).path("code").asInt())
                .isEqualTo(50003);
        verify(chain, never()).doFilter(request, response);
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains("reason=AUTH_DEPENDENCY_UNAVAILABLE", "code=50003", "httpStatus=503");
    }

    @Test
    void missingAuthorizationPassesThrough() throws Exception {
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                mock(JwtService.class),
                mock(AuthSessionService.class),
                new SecurityErrorWriter(objectMapper, false)
        );
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }
}

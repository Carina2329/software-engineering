package com.campus.contest.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.trace.TraceContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityErrorWriterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private Logger logger;
    private ListAppender<ILoggingEvent> logs;
    private SecurityErrorWriter writer;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(SecurityErrorWriter.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        writer = new SecurityErrorWriter(objectMapper, true);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logs.stop();
        TraceContext.clear();
    }

    @Test
    void writes401AndWarnWithoutLeakingTokensOrQueryString() throws Exception {
        String traceId = TraceContext.startTrace("trace_writer_1234567890");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        request.setQueryString("token=secret-query");
        request.addHeader("Authorization", "Bearer secret-jwt");
        request.addHeader("Cookie", "refresh_token=secret-cookie");
        request.addHeader("X-Real-IP", "203.0.113.7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.writeSecurityError(
                request,
                response,
                ErrorCode.UNAUTHENTICATED,
                SecurityErrorReason.UNAUTHENTICATED,
                null
        );

        assertThat(response.getStatus()).isEqualTo(401);
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.path("code").asInt()).isEqualTo(30001);
        assertThat(body.path("trace_id").asText()).isEqualTo(traceId);
        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains(
                        "reason=UNAUTHENTICATED",
                        "code=30001",
                        "httpStatus=401",
                        "method=GET",
                        "uri=/api/v1/test",
                        "ip=203.0.113.7"
                )
                .doesNotContain("secret-query", "secret-jwt", "secret-cookie");
        assertThat(event.getMDCPropertyMap()).containsEntry(TraceContext.MDC_KEY, traceId);
    }

    @Test
    void writes403WithAuthenticatedUserRoles() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(
                12L,
                "session-1",
                Set.of("SCHOOL_ADMIN"),
                Set.of("system:log:list"),
                Set.of("ORGANIZATION")
        );
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(user, null, user.authorities());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.writeSecurityError(
                request,
                response,
                ErrorCode.FUNCTION_FORBIDDEN,
                SecurityErrorReason.ACCESS_DENIED,
                authentication
        );

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(response.getContentAsString()).path("code").asInt())
                .isEqualTo(30003);
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.WARN);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains("reason=ACCESS_DENIED", "userId=12", "roles=[SCHOOL_ADMIN]");
    }

    @Test
    void writes503AsErrorInsteadOfUnauthorized() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        writer.writeSecurityError(
                request,
                response,
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getMessage(),
                SecurityErrorReason.AUTH_DEPENDENCY_UNAVAILABLE,
                null
        );

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(objectMapper.readTree(response.getContentAsString()).path("code").asInt())
                .isEqualTo(50003);
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains(
                        "reason=AUTH_DEPENDENCY_UNAVAILABLE",
                        "code=50003",
                        "httpStatus=503"
                )
                .doesNotContain("安全访问被拒绝");
    }
}

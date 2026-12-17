package com.campus.contest.module.system;

import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.entity.SysOperLogDO;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.impl.AuditLogServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuditLogServiceImplTest {

    private static final Clock SHANGHAI_CLOCK = Clock.fixed(
            Instant.parse("2026-12-16T12:00:00Z"),
            ZoneId.of("Asia/Shanghai")
    );

    @AfterEach
    void cleanTrace() {
        TraceContext.clear();
    }

    @Test
    void redactsSensitiveValuesAndCarriesTraceId() {
        String traceId = TraceContext.startTrace();
        SysOperLogMapper mapper = mock(SysOperLogMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        AuditLogServiceImpl service =
                new AuditLogServiceImpl(mapper, new LogSanitizer(objectMapper), SHANGHAI_CLOCK);
        String params = """
                {
                  "username": "student_a",
                  "password": "secret",
                  "email_code": "123456",
                  "access_token": "jwt",
                  "refresh_token": "refresh",
                  "nested": {"otp": "654321"}
                }
                """;

        service.record(new AuditLogCommand(
                1L,
                "auth",
                "LOGIN_SUCCESS",
                "/api/v1/auth/login",
                "POST",
                params,
                "127.0.0.1",
                12,
                1,
                null
        ));

        ArgumentCaptor<SysOperLogDO> captor = ArgumentCaptor.forClass(SysOperLogDO.class);
        verify(mapper).insert(captor.capture());
        SysOperLogDO log = captor.getValue();

        assertThat(log.getTraceId()).isEqualTo(traceId);
        assertThat(log.getParams()).contains("student_a", "[REDACTED]");
        assertThat(log.getParams()).doesNotContain(
                "secret", "123456", "\"jwt\"", "\"refresh\"", "654321"
        );
    }

    @Test
    void keepsLongAopParamsAsReadableValidSummaryInsteadOfRedactedMarker() throws Exception {
        SysOperLogMapper mapper = mock(SysOperLogMapper.class);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        AuditLogServiceImpl service =
                new AuditLogServiceImpl(mapper, new LogSanitizer(objectMapper), SHANGHAI_CLOCK);
        String params = "{\"password\":\"secret\",\"text\":\"" + "x".repeat(3_000) + "\"}";

        service.record(new AuditLogCommand(
                1L,
                "FILE",
                "UPLOAD_INIT",
                "/api/v1/uploads",
                "POST",
                params,
                "127.0.0.1",
                10,
                0,
                null
        ));

        ArgumentCaptor<SysOperLogDO> captor = ArgumentCaptor.forClass(SysOperLogDO.class);
        verify(mapper).insert(captor.capture());
        String stored = captor.getValue().getParams();

        assertThat(stored.length()).isLessThanOrEqualTo(LogSanitizer.MAX_PAYLOAD_LENGTH);
        assertThat(objectMapper.readTree(stored).path("truncated").asBoolean()).isTrue();
        assertThat(stored)
                .contains("[REDACTED]")
                .doesNotContain("secret", "[UNSERIALIZABLE]");
        assertThat(stored).isNotEqualTo("[REDACTED]");
    }

    @Test
    void writesShanghaiLocalTimeEvenWhenClockZoneIsUtc() {
        SysOperLogMapper mapper = mock(SysOperLogMapper.class);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        Clock utcClock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneId.of("UTC"));
        AuditLogServiceImpl service =
                new AuditLogServiceImpl(mapper, new LogSanitizer(objectMapper), utcClock);

        service.record(new AuditLogCommand(
                1L,
                "FILE",
                "UPLOAD_INIT",
                "/api/v1/uploads",
                "POST",
                null,
                "127.0.0.1",
                10,
                0,
                null
        ));

        ArgumentCaptor<SysOperLogDO> captor = ArgumentCaptor.forClass(SysOperLogDO.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getCreatedAt())
                .isEqualTo(LocalDateTime.of(2026, 12, 16, 20, 0));
    }
}

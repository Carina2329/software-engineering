package com.campus.contest.common.log;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.campus.contest.common.BizException;
import com.campus.contest.common.Result;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.campus.contest.module.work.dto.UploadDtos;
import com.campus.contest.security.AuthenticatedUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OperationLogRecorderTest {

    private AuditLogService auditLogService;
    private LogSanitizer sanitizer;
    private OperationLogRecorder recorder;
    private Logger operationLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        auditLogService = mock(AuditLogService.class);
        sanitizer = new LogSanitizer(new ObjectMapper().findAndRegisterModules());
        recorder = new OperationLogRecorder(sanitizer, auditLogService, true);
        operationLogger = (Logger) LoggerFactory.getLogger("OPERATION_LOG");
        logs = new ListAppender<>();
        logs.start();
        operationLogger.addAppender(logs);
        prepareRequestContext();
    }

    @AfterEach
    void tearDown() {
        operationLogger.detachAppender(logs);
        logs.stop();
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        TraceContext.clear();
    }

    @Test
    void writesSuccessLogAndPersistsDatabaseAuditWhenRequested() {
        String traceId = TraceContext.startTrace("trace_operation_1234567890");
        UploadDtos.InitResponse response = new UploadDtos.InitResponse();
        response.setUploadId("77");
        response.setFileId("88");
        OperationLogRecorder.Invocation invocation = new OperationLogRecorder.Invocation(
                "FILE",
                "UPLOAD_INIT",
                true,
                true,
                "init",
                new String[]{"request", "idempotencyKey"},
                new Object[]{Map.of(
                        "fileName", "project.pdf",
                        "password", "secret-password"
                ), "idem-1"},
                Result.ok(response),
                null,
                TimeUnit.MILLISECONDS.toNanos(25)
        );

        recorder.record(invocation);

        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage())
                .contains(
                        "event=OPERATION",
                        "module=FILE",
                        "operation=UPLOAD_INIT",
                        "handler=init",
                        "userId=5",
                        "method=POST",
                        "uri=/api/v1/uploads",
                        "ip=203.0.113.8",
                        "result=SUCCESS",
                        "errorCode=0",
                        "durationMs=25",
                        "\"upload_id\":\"77\"",
                        "\"password\":\"[REDACTED]\""
                )
                .doesNotContain("secret-password");
        assertThat(event.getMDCPropertyMap()).containsEntry(TraceContext.MDC_KEY, traceId);

        ArgumentCaptor<AuditLogCommand> captor = ArgumentCaptor.forClass(AuditLogCommand.class);
        verify(auditLogService).record(captor.capture());
        AuditLogCommand command = captor.getValue();
        assertThat(command.userId()).isEqualTo(5L);
        assertThat(command.module()).isEqualTo("FILE");
        assertThat(command.operation()).isEqualTo("UPLOAD_INIT");
        assertThat(command.requestMethod()).isEqualTo("POST");
        assertThat(command.requestUri()).isEqualTo("/api/v1/uploads");
        assertThat(command.ip()).isEqualTo("203.0.113.8");
        assertThat(command.result()).isZero();
        assertThat(command.traceId()).isEqualTo(traceId);
        assertThat(command.params())
                .contains("\"upload_id\":\"77\"", "\"password\":\"[REDACTED]\"")
                .doesNotContain("secret-password");
    }

    @Test
    void doesNotDuplicateDatabaseAuditForExistingTransactionalAuditEndpoints() {
        OperationLogRecorder.Invocation invocation = new OperationLogRecorder.Invocation(
                "WORK",
                "WORK_SUBMISSION_SUBMIT",
                false,
                true,
                "submit",
                new String[]{"submissionId"},
                new Object[]{12L},
                Result.ok(Map.of("id", "12")),
                null,
                TimeUnit.MILLISECONDS.toNanos(8)
        );

        recorder.record(invocation);

        verifyNoInteractions(auditLogService);
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains("operation=WORK_SUBMISSION_SUBMIT", "result=SUCCESS");
    }

    @Test
    void recordsBusinessFailureCodeAtWarn() {
        OperationLogRecorder.Invocation invocation = new OperationLogRecorder.Invocation(
                "FILE",
                "UPLOAD_MERGE",
                true,
                false,
                "merge",
                new String[]{"uploadId"},
                new Object[]{77L},
                null,
                new BizException(409, "分片未上传完整"),
                TimeUnit.MILLISECONDS.toNanos(5)
        );

        recorder.record(invocation);

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.WARN);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains("result=FAIL", "errorCode=409", "params=-");
        ArgumentCaptor<AuditLogCommand> captor = ArgumentCaptor.forClass(AuditLogCommand.class);
        verify(auditLogService).record(captor.capture());
        assertThat(captor.getValue().result()).isEqualTo(409);
        assertThat(captor.getValue().params()).isNull();
    }

    @Test
    void databaseFailureDoesNotChangeBusinessResultOrSuppressFileLog() {
        doThrow(new RuntimeException("database down"))
                .when(auditLogService).record(any(AuditLogCommand.class));
        OperationLogRecorder.Invocation invocation = new OperationLogRecorder.Invocation(
                "FILE",
                "UPLOAD_INIT",
                true,
                false,
                "init",
                null,
                new Object[0],
                Result.ok(Map.of("upload_id", "9")),
                null,
                TimeUnit.MILLISECONDS.toNanos(1)
        );

        assertThatCode(() -> recorder.record(invocation)).doesNotThrowAnyException();

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage()).contains("response_ids", "\"upload_id\":\"9\"");
    }

    @Test
    void sanitizerFailureFallsBackToMarkerAndStillWritesOperationLog() {
        LogSanitizer failingSanitizer = mock(LogSanitizer.class);
        when(failingSanitizer.sanitizePayload(any(), any(), anyBoolean(), any()))
                .thenThrow(new RuntimeException("serializer broken"));
        OperationLogRecorder failingRecorder =
                new OperationLogRecorder(failingSanitizer, auditLogService, true);

        assertThatCode(() -> failingRecorder.record(simpleInvocation())).doesNotThrowAnyException();

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage())
                .contains("params=[UNSERIALIZABLE]");
    }

    private OperationLogRecorder.Invocation simpleInvocation() {
        return new OperationLogRecorder.Invocation(
                "FILE",
                "UPLOAD_INIT",
                false,
                true,
                "init",
                null,
                new Object[0],
                null,
                null,
                TimeUnit.MILLISECONDS.toNanos(1)
        );
    }

    private void prepareRequestContext() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/uploads");
        request.setRemoteAddr("10.0.0.2");
        request.addHeader("X-Real-IP", "203.0.113.8");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        AuthenticatedUser user = new AuthenticatedUser(
                5L,
                "session-5",
                Set.of("STUDENT"),
                Set.of("file:upload"),
                Set.of("SELF")
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities())
        );
    }
}

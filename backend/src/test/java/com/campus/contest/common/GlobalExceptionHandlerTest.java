package com.campus.contest.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.campus.contest.common.trace.TraceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attachLogs() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void cleanTrace() {
        logger.detachAppender(logs);
        logs.stop();
        TraceContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void mapsAuthDependencyCodeToHttp503AndKeepsTraceId() {
        String traceId = TraceContext.startTrace();
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<Object>> response = handler.handleBiz(
                new BizException(
                        ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                        ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getMessage(),
                        Map.of("retryable", true)
                )
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(50003);
        assertThat(response.getBody().getTraceId()).isEqualTo(traceId);
    }

    @Test
    void keepsLegacyHttpStyleBizCodesWorking() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<Object>> response = handler.handleBiz(
                new BizException(422, "校验失败")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(422);
    }

    @Test
    void mapsMissingMultipartPartToExistingInvalidParameterCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Result<Object>> response = handler.handleMissingOrInvalidParameter(
                new MissingServletRequestPartException("files")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode());
    }

    @Test
    void logs4xxBusinessFailureAtWarnWithoutThrowable() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(
                new MockHttpServletRequest("POST", "/api/v1/contests")
        ));
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        handler.handleBiz(new BizException(ErrorCode.INVALID_PARAM.getCode(), "参数错误"));

        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("code=10001", "httpStatus=400", "method=POST", "uri=/api/v1/contests");
        assertThat(event.getThrowableProxy()).isNull();
    }

    @Test
    void logs5xxBusinessFailureAtError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        handler.handleBiz(new BizException(
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getMessage()
        ));

        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("code=50003", "httpStatus=503");
        assertThat(event.getThrowableProxy()).isNotNull();
    }

    @Test
    void logsUnexpectedFailureAtErrorWithThrowable() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        handler.handleOther(new IllegalStateException("database offline"));

        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("未预期异常");
        assertThat(event.getThrowableProxy()).isNotNull();
    }
}

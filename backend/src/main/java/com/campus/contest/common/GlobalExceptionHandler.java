package com.campus.contest.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.List;

/**
 * 全局异常处理：任何未捕获异常统一转成 Result 格式返回，前端无需处理多种错误结构。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Object>> handleBiz(BizException e) {
        HttpStatus status = ErrorCode.resolveHttpStatus(e.getCode());
        if (status.is5xxServerError()) {
            log.error(
                    "业务请求异常: code={} httpStatus={} method={} uri={}",
                    e.getCode(), status.value(), currentRequestMethod(), currentRequestUri(), e
            );
        } else {
            log.warn(
                    "业务请求失败: code={} httpStatus={} method={} uri={}",
                    e.getCode(), status.value(), currentRequestMethod(), currentRequestUri()
            );
        }
        Result<Object> result = Result.fail(e.getCode(), e.getMessage());
        result.setData(e.getData());
        return ResponseEntity.status(status).body(result);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Object>> handleValidation(MethodArgumentNotValidException e) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .toList();
        return response(ErrorCode.INVALID_PARAM, details);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Object>> handleConstraintViolation(ConstraintViolationException e) {
        List<String> details = e.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .toList();
        return response(ErrorCode.INVALID_PARAM, details);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Object>> handleUnreadableBody(HttpMessageNotReadableException e) {
        return response(ErrorCode.MALFORMED_REQUEST_BODY, null);
    }

    @ExceptionHandler({
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<Result<Object>> handleMissingOrInvalidParameter(Exception e) {
        return response(ErrorCode.INVALID_PARAM, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleOther(Exception e) {
        log.error(
                "未预期异常: method={} uri={}",
                currentRequestMethod(), currentRequestUri(), e
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    private ResponseEntity<Result<Object>> response(ErrorCode errorCode, Object data) {
        int detailCount = data instanceof List<?> list ? list.size() : 0;
        log.warn(
                "请求参数校验失败: code={} httpStatus={} method={} uri={} detailCount={}",
                errorCode.getCode(),
                errorCode.getHttpStatus().value(),
                currentRequestMethod(),
                currentRequestUri(),
                detailCount
        );
        Result<Object> result = Result.fail(errorCode, data);
        return ResponseEntity.status(errorCode.getHttpStatus()).body(result);
    }

    private String currentRequestMethod() {
        HttpServletRequest request = currentRequest();
        return request == null ? "-" : request.getMethod();
    }

    private String currentRequestUri() {
        HttpServletRequest request = currentRequest();
        return request == null ? "-" : request.getRequestURI();
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}

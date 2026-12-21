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
 * 全局异常与错误日志统一处理器。
 *
 * <p>该组件同时完成两件事：</p>
 * <ol>
 *   <li>把 Controller、校验器和 Spring MVC 抛出的异常映射为固定 HTTP 状态及统一
 *       {@link Result} 结构，保证前端只处理一种响应格式；</li>
 *   <li>按严重程度写入结构化日志：业务 4xx 使用 WARN，5xx 和未预期异常使用 ERROR，
 *       所有日志都由当前 MDC 自动附带 traceId。</li>
 * </ol>
 *
 * <p>日志只记录错误码、HTTP 状态、请求方法和 URI，不把请求体、堆栈作为响应返回给用户。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常。
     *
     * <p>HTTP 状态由 {@link ErrorCode#resolveHttpStatus(Integer)} 统一决定；4xx 业务拒绝
     * 仅记录 WARN，5xx 依赖或内部错误才记录完整异常栈。响应 data 保留业务异常附带的结构化
     * 详情，前端可据此提示冲突原因或需重试的分片。</p>
     */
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

    /**
     * 处理 Bean Validation 的请求体字段校验错误。
     *
     * <p>只返回字段名和默认校验消息，不回传被拒绝的原始值，避免密码、邮箱等信息进入响应和
     * 观测链路。</p>
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Object>> handleValidation(MethodArgumentNotValidException e) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .toList();
        return response(ErrorCode.INVALID_PARAM, details);
    }

    /** 处理方法参数级约束校验错误，返回字段路径和消息摘要。 */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Object>> handleConstraintViolation(ConstraintViolationException e) {
        List<String> details = e.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .toList();
        return response(ErrorCode.INVALID_PARAM, details);
    }

    /**
     * 处理 JSON 请求体无法解析的情况。
     *
     * <p>解析错误可能包含原始请求片段，因此不把底层消息返回给调用方，统一使用固定错误码。</p>
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Object>> handleUnreadableBody(HttpMessageNotReadableException e) {
        return response(ErrorCode.MALFORMED_REQUEST_BODY, null);
    }

    /** 处理缺少参数、缺少请求头、参数类型不匹配等通用请求错误。 */
    @ExceptionHandler({
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<Result<Object>> handleMissingOrInvalidParameter(Exception e) {
        return response(ErrorCode.INVALID_PARAM, null);
    }

    /** 兜底处理所有未预期异常，记录 ERROR 日志但不向客户端暴露异常类型和堆栈。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleOther(Exception e) {
        log.error(
                "未预期异常: method={} uri={}",
                currentRequestMethod(), currentRequestUri(), e
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 参数校验统一响应。
     *
     * <p>日志只记录详情数量，不记录每个字段原值；响应仍返回结构化 details 供前端定位输入错误。</p>
     */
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

    /** 返回当前请求方法；非 Web 线程返回占位符。 */
    private String currentRequestMethod() {
        HttpServletRequest request = currentRequest();
        return request == null ? "-" : request.getMethod();
    }

    /** 返回不包含查询参数的 URI，避免 trace/回调参数进入错误日志。 */
    private String currentRequestUri() {
        HttpServletRequest request = currentRequest();
        return request == null ? "-" : request.getRequestURI();
    }

    /** 从 Spring 线程上下文读取当前请求，没有请求对象时安全返回 null。 */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}

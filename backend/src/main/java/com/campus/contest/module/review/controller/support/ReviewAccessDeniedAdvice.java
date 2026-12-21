package com.campus.contest.module.review.controller.support;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.review.controller.ReviewController;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 将评审接口的方法级鉴权失败稳定转换为 HTTP 403 + 30003。
 *
 * <p>公共 {@code GlobalExceptionHandler} 的兜底 {@code Exception} 处理器会把
 * {@code @PreAuthorize} 抛出的 {@link AccessDeniedException} 转成 500。本类只作用于
 * {@link ReviewController}，不修改公共异常处理，也不复制权限判断。</p>
 */
@RestControllerAdvice(assignableTypes = ReviewController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class ReviewAccessDeniedAdvice {

    /** 捕获评审 Controller 的方法级权限拒绝，返回统一功能无权限响应。 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException exception) {
        log.warn("评审接口方法级权限校验未通过: {}", exception.getMessage());
        return ResponseEntity
                .status(ErrorCode.FUNCTION_FORBIDDEN.getHttpStatus())
                .body(Result.fail(ErrorCode.FUNCTION_FORBIDDEN));
    }
}
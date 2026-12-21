package com.campus.contest.module.dashboard.controller.support;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 数字大屏控制器的方法级权限拒绝处理器。
 *
 * <p>只作用于 {@code com.campus.contest.module.dashboard.controller} 包及其子包，
 * 并以最高优先级执行，确保 {@code @PreAuthorize} 抛出的
 * {@link AccessDeniedException} 优先在此转换为数字大屏约定的统一响应，而不是
 * 落到通用异常处理逻辑。</p>
 *
 * <p>返回 HTTP 403 与业务码 {@code FUNCTION_FORBIDDEN}（功能权限不足），并记录
 * 告警日志。这里只输出异常消息，不输出请求参数或其他敏感数据。</p>
 */
@RestControllerAdvice(basePackages = "com.campus.contest.module.dashboard.controller")
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class DashboardAccessDeniedAdvice {

    /** 将方法级权限拒绝转换为统一的 403 功能权限不足响应。 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException exception) {
        // 记录方法级权限拒绝告警，仅输出异常消息，不记录请求参数。
        log.warn("数字大屏方法级权限校验未通过: {}", exception.getMessage());
        // 返回 HTTP 403 与功能权限不足业务码的统一失败响应。
        return ResponseEntity
                // 使用 FUNCTION_FORBIDDEN 对应的 HTTP 状态码。
                .status(ErrorCode.FUNCTION_FORBIDDEN.getHttpStatus())
                // 响应体使用统一 Result 失败结构。
                .body(Result.fail(ErrorCode.FUNCTION_FORBIDDEN));
    }
}

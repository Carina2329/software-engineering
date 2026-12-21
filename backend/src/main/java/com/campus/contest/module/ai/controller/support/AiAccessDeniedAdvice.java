package com.campus.contest.module.ai.controller.support;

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
 * 将 AI 模块 Controller 方法级鉴权失败稳定转换为 HTTP 403 + 30003。
 */
@RestControllerAdvice(basePackages = "com.campus.contest.module.ai.controller")
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class AiAccessDeniedAdvice {

    /**
     * 捕获 AI 模块 Controller 内抛出的 {@link AccessDeniedException}，统一返回
     * 功能无权限错误码对应的 HTTP 状态和统一响应体，避免落到通用异常处理导致状态码不一致。
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException exception) {
        // 记录方法级鉴权失败的告警日志，便于排查越权访问
        log.warn("AI 模块方法级权限校验未通过: {}", exception.getMessage());
        // 按功能无权限错误码对应的 HTTP 状态和统一响应体返回 403
        return ResponseEntity
                // 设置 HTTP 状态码为 FUNCTION_FORBIDDEN 对应的状态
                .status(ErrorCode.FUNCTION_FORBIDDEN.getHttpStatus())
                // 响应体为带 FUNCTION_FORBIDDEN 错误码的统一失败结构
                .body(Result.fail(ErrorCode.FUNCTION_FORBIDDEN));
    }
}

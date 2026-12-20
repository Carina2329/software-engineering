package com.campus.contest.module.system.controller.support;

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
 * {@code @PreAuthorize} 拒绝访问时的统一响应（system 与 work 两个 Controller 包）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>类型：Spring MVC 的局部增强通知（{@code @RestControllerAdvice}），不是业务服务。</li>
 *   <li>作用范围：只覆盖 {@code com.campus.contest.module.system.controller} 与
 *       {@code com.campus.contest.module.work.controller} 两个包内的控制器。</li>
 *   <li>唯一职责：把方法级鉴权（{@code @PreAuthorize}）抛出的 {@link AccessDeniedException}
 *       转换为 HTTP 403 + 业务码 30003（FUNCTION_FORBIDDEN）的统一 {@link Result} 结构。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>为什么需要它：公共 GlobalExceptionHandler 里的 {@code @ExceptionHandler(Exception.class)}
 *       会先命中方法级鉴权抛出的 AccessDeniedException，把它变成 500，
 *       导致「非管理员访问管理接口返回 403」无法成立。</li>
 *   <li>为什么不直接改公共处理器：本类只覆盖本分支新增/修改的接口，返回码仍沿用全局统一的
 *       Result + 30003；后续若公共 GlobalExceptionHandler 补上 AccessDeniedException 处理，可直接删除本类。</li>
 *   <li>优先级：{@code @Order(Ordered.HIGHEST_PRECEDENCE)} 保证先于公共兜底处理器匹配。</li>
 * </ul>
 */
@RestControllerAdvice(basePackages = {
        "com.campus.contest.module.system.controller",
        "com.campus.contest.module.work.controller"
})
@Order(Ordered.HIGHEST_PRECEDENCE) // 最高优先级，确保比公共兜底异常处理器先匹配
@Slf4j
public class RbacAccessDeniedAdvice {

    /**
     * 处理方法级权限校验失败。
     *
     * <p>实现：记录 WARN 日志（便于审计越权尝试），返回 HTTP 403 与统一业务码 30003。</p>
     *
     * @param exception Spring Security 抛出的拒绝访问异常
     * @return 403 + Result.fail(30003)
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException exception) {
        // 记录越权访问告警日志（不返回异常细节给客户端）
        log.warn("方法级权限校验未通过: {}", exception.getMessage());
        // 构造 403 响应：HTTP 状态取错误码定义的状态，响应体使用统一 Result 失败结构
        return ResponseEntity
                .status(ErrorCode.FUNCTION_FORBIDDEN.getHttpStatus())
                .body(Result.fail(ErrorCode.FUNCTION_FORBIDDEN));
    }
}
package com.campus.contest.module.review.controller.support;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.review.controller.ReviewRankingController;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 评审成绩排名接口的方法级鉴权失败处理（只作用于 {@link ReviewRankingController}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>类型：Spring MVC 的局部异常通知（{@code @RestControllerAdvice}），不是业务服务。</li>
 *   <li>作用范围：{@code assignableTypes = ReviewRankingController.class}，仅覆盖评审排名控制器。</li>
 *   <li>唯一职责：把 @PreAuthorize 抛出的 {@link AccessDeniedException} 转换为 HTTP 403 + 业务码 30003。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>背景与 system/work 模块的 RbacAccessDeniedAdvice 相同：公共 GlobalExceptionHandler 的兜底
 *       {@code @ExceptionHandler(Exception.class)} 会先接住 AccessDeniedException 并转成 500，
 *       导致“无 review:result:view 权限访问排名/导出应返回 403”不成立。</li>
 *   <li>本类不改公共异常处理器，也不修改其他接口的既有行为；{@code @Order(Ordered.HIGHEST_PRECEDENCE)}
 *       保证优先于公共兜底处理器匹配；后续若公共处理器补上 AccessDeniedException 处理，可直接删除本类。</li>
 * </ul>
 */
@RestControllerAdvice(assignableTypes = ReviewRankingController.class)
@Order(Ordered.HIGHEST_PRECEDENCE) // 最高优先级，先于公共兜底异常处理器匹配
@Slf4j
public class ReviewRankingAccessDeniedAdvice {

    /**
     * 处理评审成绩排名接口的方法级权限校验失败。
     *
     * @param exception Spring Security 抛出的拒绝访问异常
     * @return HTTP 403 + 统一 Result.fail(30003)
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException exception) {
        // 记录越权访问告警日志，便于排查
        log.warn("评审成绩排名接口方法级权限校验未通过: {}", exception.getMessage());
        // 按错误码定义返回 403 与统一失败响应体
        return ResponseEntity
                .status(ErrorCode.FUNCTION_FORBIDDEN.getHttpStatus())
                .body(Result.fail(ErrorCode.FUNCTION_FORBIDDEN));
    }
}
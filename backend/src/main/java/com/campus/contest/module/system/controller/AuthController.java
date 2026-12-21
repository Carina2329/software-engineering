package com.campus.contest.module.system.controller;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.system.dto.LoginRequest;
import com.campus.contest.module.system.service.AuthAuditService;
import com.campus.contest.module.system.service.AuthLoginService;
import com.campus.contest.module.system.service.AuthTokenService;
import com.campus.contest.module.system.vo.AuthTokenData;
import com.campus.contest.security.AuthCookieService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录、退出和刷新令牌 HTTP 接口（EP-001、EP-002、EP-070）。
 *
 * <p>实现方式：Spring MVC + Bean Validation 接收登录请求，由 AuthLoginService 校验账号密码/
 * 邮箱 OTP 并通过 JwtService、AuthSessionService 创建 JWT 与 Redis 会话；Refresh Token 写入
 * HttpOnly Cookie，响应同时下发 CSRF Token。refresh/logout 使用 Cookie、CSRF 和
 * Idempotency-Key，认证结果通过 AuthAuditService 记录最小审计字段。</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthLoginService loginService;
    private final AuthTokenService tokenService;
    private final AuthCookieService cookieService;
    private final CsrfTokenRepository csrfTokenRepository;
    private final AuthAuditService auditService;

    @PostMapping("/login")
    public Result<AuthTokenData> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse response
    ) {
        long started = System.nanoTime();
        String clientIp = servletRequest.getRemoteAddr();
        try {
            AuthTokenService.LoginResult result = loginService.login(request, clientIp);
            auditService.recordLogin(
                    request,
                    parseUserId(result.tokenData().user().id()),
                    clientIp,
                    0,
                    System.nanoTime() - started,
                    servletRequest.getRequestURI()
            );
            cookieService.writeRefreshToken(response, result.refreshToken());
            refreshCsrfCookie(servletRequest, response);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            return Result.ok(result.tokenData());
        } catch (BizException e) {
            auditService.recordLogin(
                    request,
                    null,
                    clientIp,
                    e.getCode(),
                    System.nanoTime() - started,
                    servletRequest.getRequestURI()
            );
            throw e;
        }
    }

    @PostMapping("/refresh")
    public Result<AuthTokenData> refresh(
            @CookieValue(name = AuthCookieService.REFRESH_COOKIE_NAME, required = false)
            String refreshToken,
            HttpServletRequest servletRequest,
            HttpServletResponse response
    ) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BizException(
                    ErrorCode.UNAUTHENTICATED.getCode(),
                    ErrorCode.UNAUTHENTICATED.getMessage()
            );
        }
        AuthTokenService.LoginResult result = tokenService.refresh(refreshToken);
        cookieService.writeRefreshToken(response, result.refreshToken());
        refreshCsrfCookie(servletRequest, response);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return Result.ok(result.tokenData());
    }

    @PostMapping("/logout")
    public Result<Void> logout(
            @CookieValue(name = AuthCookieService.REFRESH_COOKIE_NAME, required = false)
            String refreshToken,
            @RequestHeader(name = "Idempotency-Key", required = true) String idempotencyKey,
            HttpServletRequest servletRequest,
            HttpServletResponse response
    ) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BizException(
                    ErrorCode.UNAUTHENTICATED.getCode(),
                    ErrorCode.UNAUTHENTICATED.getMessage()
            );
        }
        long started = System.nanoTime();
        String clientIp = servletRequest.getRemoteAddr();
        try {
            tokenService.logout(refreshToken, idempotencyKey);
            auditService.recordLogout(
                    clientIp,
                    0,
                    System.nanoTime() - started,
                    servletRequest.getRequestURI()
            );
            cookieService.clearRefreshToken(response);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            return Result.ok();
        } catch (BizException e) {
            auditService.recordLogout(
                    clientIp,
                    e.getCode(),
                    System.nanoTime() - started,
                    servletRequest.getRequestURI()
            );
            throw e;
        }
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Result<Void>> handleMissingHeader(MissingRequestHeaderException ignored) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.<Void>fail(ErrorCode.INVALID_PARAM));
    }

    private void refreshCsrfCookie(
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        CsrfToken token = csrfTokenRepository.generateToken(request);
        csrfTokenRepository.saveToken(token, request, response);
    }

    private Long parseUserId(String userId) {
        try {
            return Long.valueOf(userId);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

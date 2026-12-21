package com.campus.contest.security;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * 解析 Bearer JWT，并在每个受保护请求上确认对应 Redis 会话仍有效。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 → security 包认证过滤器，由 {@link SecurityConfig} 挂在
 *       UsernamePasswordAuthenticationFilter 之前，每个请求最多执行一次（OncePerRequestFilter）。</li>
 *   <li>依赖：{@link JwtService}（验签并解析 Access JWT）、{@link AuthSessionService}（按 sid 查 Redis 会话）、
 *       {@link SecurityErrorWriter}（输出统一错误响应）。</li>
 *   <li>放行范围：URI 以 /api/v1/auth/ 开头的认证接口直接跳过（shouldNotFilter），它们自行校验验证码/OTP。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>无 Authorization 头或为空</b>：不设置 Authentication，直接放行给后续授权规则——
 *       受保护接口会由 SecurityConfig 的 authenticationEntryPoint 返回 401。</li>
 *   <li><b>格式错误</b>：不以 "Bearer " 开头或没有 token 内容 → 清空上下文并直接输出
 *       TOKEN_EXPIRED_OR_REVOKED（TOKEN_MALFORMED）。</li>
 *   <li><b>JWT 解析</b>：jwtService.decode 验签 + 校验 exp/iss；取 sub（用户 ID）与 sid（会话 ID），任一缺失按 JwtException 处理。</li>
 *   <li><b>Redis 会话校验（双重校验）</b>：sessionService.find(sid) 必须存在、会话 userId 与 sub 一致、
 *       且 refreshExpiresAt 未过期；否则清空上下文并返回 TOKEN_EXPIRED_OR_REVOKED（被吊销、登出或过期）。</li>
 *   <li><b>建立认证</b>：AuthSession#toPrincipal 转成 AuthenticatedUser（含 roleCodes/permissionCodes/dataScopes），
 *       构造 UsernamePasswordAuthenticationToken，authorities 来自 AuthenticatedUser#authorities()
 *       （ROLE_<角色码> 与权限码），后续 @PreAuthorize hasAuthority('xxx') 即比对这里的权限码。</li>
 *   <li><b>依赖异常</b>：捕获 BizException 并交给 errorWriter 输出原业务码；若为 AUTH_IDEMPOTENCY_UNAVAILABLE
 *       等认证依赖不可用（Redis/幂等/队列，业务码 50003），reason 标记 AUTH_DEPENDENCY_UNAVAILABLE（HTTP 503 可重试）。</li>
 * </ol>
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** Authorization 头前缀（区分大小写，标准写法 "Bearer "）。 */
    private static final String BEARER_PREFIX = "Bearer ";

    /** JWT 验签与解码服务。 */
    private final JwtService jwtService;
    /** Redis 会话服务：按 sid 查询会话并转认证主体。 */
    private final AuthSessionService sessionService;
    /** 统一安全错误输出器。 */
    private final SecurityErrorWriter errorWriter;

    /** /api/v1/auth/** 认证接口（登录、注册、验证码、邮件 OTP、找回密码、刷新、退出）不走本过滤器。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path != null && path.startsWith("/api/v1/auth/");
    }

    /**
     * 过滤主逻辑：Bearer JWT → Redis 会话 → SecurityContext。
     * 任一步失败都清空 SecurityContext 并直接写 JSON 错误响应（不再进入后续过滤器链）。
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        // ① 没有 Authorization 头：交给授权规则决定是否 401（匿名接口可继续访问）
        if (authorization == null || authorization.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }
        // ② 不是合法的 Bearer 格式：直接拒绝
        if (!authorization.startsWith(BEARER_PREFIX) || authorization.length() <= BEARER_PREFIX.length()) {
            SecurityContextHolder.clearContext();
            errorWriter.writeSecurityError(
                    request,
                    response,
                    ErrorCode.TOKEN_EXPIRED_OR_REVOKED,
                    SecurityErrorReason.TOKEN_MALFORMED,
                    null
            );
            return;
        }

        // ③ 去掉 "Bearer " 前缀后验签解析 JWT
        String rawToken = authorization.substring(BEARER_PREFIX.length()).trim();
        try {
            Jwt jwt = jwtService.decode(rawToken);
            String subject = jwt.getSubject(); // sub = 用户 ID（只含非敏感字段）
            String sessionId = jwt.getClaimAsString("sid"); // sid = Redis 会话 ID（同时用于吊销）
            if (subject == null || subject.isBlank() || sessionId == null || sessionId.isBlank()) {
                throw new JwtException("JWT 缺少会话标识");
            }

            // ④ Redis 会话必须存在、归属同一用户、且 Refresh 有效期未过（封禁/改角色/授权后会话已被吊销）
            Optional<AuthSession> session = sessionService.find(sessionId);
            if (session.isEmpty()
                    || !subject.equals(String.valueOf(session.get().userId()))
                    || (session.get().refreshExpiresAt() != null
                    && session.get().refreshExpiresAt().isBefore(java.time.Instant.now()))) {
                SecurityContextHolder.clearContext();
                errorWriter.writeSecurityError(
                        request,
                        response,
                        ErrorCode.TOKEN_EXPIRED_OR_REVOKED,
                        SecurityErrorReason.TOKEN_EXPIRED_OR_REVOKED,
                        null
                );
                return;
            }

            // ⑤ 会话 → AuthenticatedUser → SecurityContext（权限码成为 hasAuthority 的比对来源）
            AuthenticatedUser principal = session.get().toPrincipal();
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            filterChain.doFilter(request, response);
        } catch (JwtException | IllegalArgumentException e) {
            // 签名错误、已过期、iss 不匹配、格式非法等：统一按凭证失效处理
            SecurityContextHolder.clearContext();
            errorWriter.writeSecurityError(
                    request,
                    response,
                    ErrorCode.TOKEN_EXPIRED_OR_REVOKED,
                    SecurityErrorReason.TOKEN_EXPIRED_OR_REVOKED,
                    null
            );
        } catch (BizException e) {
            // 会话/幂等/Redis 等依赖抛出的业务异常：保留原业务码；50003 类错误标记为依赖不可用（503）
            SecurityContextHolder.clearContext();
            SecurityErrorReason reason = e.getCode() == ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode()
                    ? SecurityErrorReason.AUTH_DEPENDENCY_UNAVAILABLE
                    : SecurityErrorReason.AUTHENTICATION_ERROR;
            errorWriter.writeSecurityError(
                    request,
                    response,
                    e.getCode(),
                    e.getMessage(),
                    reason,
                    null
            );
        }
    }
}

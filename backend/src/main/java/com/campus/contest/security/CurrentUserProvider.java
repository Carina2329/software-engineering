package com.campus.contest.security;

/**
 * 从 Spring Security 上下文中读取当前认证用户（供各业务模块统一获取“当前登录人”，不直接访问 SecurityContextHolder）。
 * 实现类：{@link SecurityCurrentUserProvider}。认证信息由 {@link JwtAuthenticationFilter} 依据 JWT + Redis 会话写入。
 */
public interface CurrentUserProvider {

    /** 返回当前登录用户 ID（principal.userId）；未认证时抛业务码 UNAUTHENTICATED 的 BizException。 */
    Long requireUserId();

    /** 返回当前登录会话 ID（principal.sessionId，即 JWT 中的 sid）；未认证时抛业务码 UNAUTHENTICATED 的 BizException。 */
    String requireSessionId();
}

package com.campus.contest.security;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * 从 Spring Security 上下文读取当前认证用户，供其他模块统一使用。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>被个人档案（EP-003/EP-004）、角色与用户授权（EP-007/EP-074/075/078）、评审排名导出（EP-120/EP-121）等服务
 *       用来取得“当前操作人 ID”，作为数据归属校验与审计日志 userId 的来源。</li>
 *   <li>requirePrincipal：从 SecurityContextHolder 取 Authentication，要求已认证且 principal 是
 *       {@link AuthenticatedUser}（由 JwtAuthenticationFilter 写入）；否则抛业务码 UNAUTHENTICATED 的 BizException。</li>
 * </ul>
 */
@Component
public class SecurityCurrentUserProvider implements CurrentUserProvider {

    /** 当前登录用户 ID（principal.userId）。 */
    @Override
    public Long requireUserId() {
        return requirePrincipal().userId();
    }

    /** 当前登录会话 ID（principal.sessionId，对应 Redis 会话与 JWT sid）。 */
    @Override
    public String requireSessionId() {
        return requirePrincipal().sessionId();
    }

    /** 取并校验当前认证主体；未登录/匿名/非 AuthenticatedUser 时抛出未认证业务异常。 */
    private AuthenticatedUser requirePrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(
                    ErrorCode.UNAUTHENTICATED.getCode(),
                    ErrorCode.UNAUTHENTICATED.getMessage()
            );
        }
        return principal;
    }
}

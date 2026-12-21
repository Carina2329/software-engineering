package com.campus.contest.security;

import java.util.Set;

/**
 * 会话查询和吊销的统一入口（RBAC 权限变更后强制用户重新登录的基础能力）。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>由 AuthSessionService（Redis 会话存储）实现；角色、角色权限、用户角色/状态变化时，
 *       RbacSideEffectServiceImpl 在数据库事务提交后调用 {@link #revokeAllSessions(Long)} 撤销受影响用户的全部会话，
 *       使旧 JWT 在下一次请求时因 Redis 会话不存在而被 JwtAuthenticationFilter 拒绝。</li>
 *   <li>{@link #revokeSession(String)} 用于退出登录时吊销当前会话；{@link #findSessionIds(Long)} 供审计与内部维护枚举有效会话。</li>
 *   <li>MySQL 事务不包含 Redis：撤销失败不得报告完全成功（由调用方转换为 503 并记录待重试审计）。</li>
 * </ul>
 */
public interface SessionRevocationService {

    /**
     * 吊销指定会话（退出登录）。
     */
    void revokeSession(String sessionId);

    /**
     * 吊销指定用户的全部会话（角色/状态/权限变化后调用，覆盖该用户所有登录端）。
     */
    void revokeAllSessions(Long userId);

    /**
     * 返回指定用户当前仍有效的会话标识，供审计和内部维护使用。
     */
    Set<String> findSessionIds(Long userId);
}

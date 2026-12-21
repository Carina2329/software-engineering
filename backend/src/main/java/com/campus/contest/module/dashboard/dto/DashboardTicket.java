package com.campus.contest.module.dashboard.dto;

/**
 * 数字大屏 WebSocket 一次性票据中保存的身份载荷。
 *
 * <p>票据签发时序列化为 JSON 写入 Redis，消费时反序列化回来。载荷只包含
 * 用户 ID 与登录会话 ID，不包含角色、权限或其他敏感信息；连接建立后仍需
 * 结合会话存储和权限快照重新校验。</p>
 */
public record DashboardTicket(
        /** 申请票据的用户 ID。 */
        Long userId,
        /** 申请票据时对应的登录会话 ID，用于校验会话是否仍有效。 */
        String sessionId
) {
}

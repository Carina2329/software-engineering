package com.campus.contest.common.idempotency;

/**
 * 幂等记录的作用域，防止不同用户或会话之间互相读取结果。
 * principalType：USER（按用户 ID 隔离，跨会话共享幂等结果）或 SESSION（按会话 ID 隔离）；
 * principalId：对应的用户 ID 或会话 ID 字符串。实现中会做 SHA-256 后再拼进 Redis 键。
 */
public record IdempotencyScope(
        PrincipalType principalType,
        String principalId
) {

    public enum PrincipalType {
        USER,
        SESSION
    }
}

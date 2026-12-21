package com.campus.contest.common.idempotency;

import java.time.Duration;
import java.util.Optional;

/**
 * 幂等记录的存储抽象（由 {@link RedisIdempotencyStore} 用 Redis Hash + Lua 脚本实现）。
 * 一个幂等键对应一条记录：status（IN_PROGRESS/COMPLETED）、fingerprint（请求指纹）、owner（持有者令牌）、result（结果 JSON）。
 */
interface IdempotencyStore {

    /**
     * 尝试获取幂等键的处理权。
     * 返回 ACQUIRED（首次获取成功并写入 IN_PROGRESS + lockTtl 过期）、COMPLETED（已完成，附带缓存结果）、
     * IN_PROGRESS（另一请求正在处理）、FINGERPRINT_MISMATCH（同键但请求内容不同）。
     */

    AcquireResult acquire(
            String key,
            String fingerprint,
            String ownerToken,
            Duration lockTtl
    );

    Optional<String> completedResult(String key, String fingerprint);

    boolean complete(String key, String ownerToken, String resultJson, Duration ttl);

    default boolean renew(String key, String ownerToken, Duration lockTtl) {
        return false;
    }

    void release(String key, String ownerToken);

    enum AcquireState {
        ACQUIRED,
        COMPLETED,
        IN_PROGRESS,
        FINGERPRINT_MISMATCH
    }

    record AcquireResult(AcquireState state, String resultJson) {
    }
}

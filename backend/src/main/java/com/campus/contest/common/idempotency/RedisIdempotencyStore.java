package com.campus.contest.common.idempotency;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 基于 Redis Hash 的幂等存储实现（对应包内接口 {@link IdempotencyStore}）。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>数据结构：每个幂等键是一个 Redis Hash，字段 status（IN_PROGRESS/COMPLETED）、fingerprint（请求指纹）、
 *       owner（持有者令牌，仅 IN_PROGRESS 期间存在）、result（结果 JSON，仅 COMPLETED 后存在）。</li>
 *   <li>原子性：所有状态迁移都用 Lua 脚本在 Redis 单线程内原子执行，避免“先读后写”的竞态：
 *       <ul>
 *         <li>ACQUIRE_SCRIPT：无记录 → 写入 IN_PROGRESS + owner 并 PEXPIRE lockTtl，返回 1（ACQUIRED）；
 *             指纹不同返回 -2（FINGERPRINT_MISMATCH）；已 COMPLETED 返回 0；其他（IN_PROGRESS）返回 2。</li>
 *         <li>COMPLETE_SCRIPT：仅当 status=IN_PROGRESS 且 owner 匹配时改为 COMPLETED、写 result、删 owner、
 *             用结果 ttl 刷新过期时间；否则返回 0。</li>
 *         <li>RELEASE_SCRIPT：仅当 owner 匹配时 DEL 整个键（业务失败释放锁，允许重试）。</li>
 *         <li>RENEW_SCRIPT：仅当 IN_PROGRESS 且 owner 匹配时 PEXPIRE 延长处理中锁。</li>
 *       </ul>
 *   </li>
 *   <li>Redis 异常（DataAccessException 或脚本返回 null/未知值）统一抛出业务码 AUTH_IDEMPOTENCY_UNAVAILABLE（50003，HTTP 503 可重试），
 *       绝不降级为“无幂等保护继续执行”。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class RedisIdempotencyStore implements IdempotencyStore {

    /** Redis Hash 字段名：状态。 */
    private static final String STATUS = "status";
    /** Redis Hash 字段名：请求指纹（SHA-256）。 */
    private static final String FINGERPRINT = "fingerprint";
    /** Redis Hash 字段名：处理中锁的持有者令牌。 */
    private static final String OWNER = "owner";
    /** Redis Hash 字段名：已完成的结果 JSON。 */
    private static final String RESULT = "result";
    /** 状态值：处理中。 */
    private static final String IN_PROGRESS = "IN_PROGRESS";
    /** 状态值：已完成。 */
    private static final String COMPLETED = "COMPLETED";

    private static final RedisScript<Long> ACQUIRE_SCRIPT = new DefaultRedisScript<>(
            """
            local status = redis.call('HGET', KEYS[1], 'status')
            if status then
                local fingerprint = redis.call('HGET', KEYS[1], 'fingerprint')
                if fingerprint ~= ARGV[1] then
                    return -2
                end
                if status == 'COMPLETED' then
                    return 0
                end
                return 2
            end
            redis.call('HSET', KEYS[1],
                'status', 'IN_PROGRESS',
                'fingerprint', ARGV[1],
                'owner', ARGV[2])
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            return 1
            """,
            Long.class
    );

    private static final RedisScript<Long> COMPLETE_SCRIPT = new DefaultRedisScript<>(
            """
            local status = redis.call('HGET', KEYS[1], 'status')
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if status ~= 'IN_PROGRESS' or owner ~= ARGV[1] then
                return 0
            end
            redis.call('HSET', KEYS[1],
                'status', 'COMPLETED',
                'result', ARGV[2])
            redis.call('HDEL', KEYS[1], 'owner')
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            return 1
            """,
            Long.class
    );

    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            """
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if owner == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """,
            Long.class
    );

    private static final RedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
            """
            local status = redis.call('HGET', KEYS[1], 'status')
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if status ~= 'IN_PROGRESS' or owner ~= ARGV[1] then
                return 0
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """,
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    /**
     * 原子抢占幂等键（ACQUIRE_SCRIPT 的 Java 包装）。
     * 脚本返回值映射：1→ACQUIRED、0→COMPLETED（再读一次 completedResult 取结果 JSON）、
     * 2→IN_PROGRESS、-2→FINGERPRINT_MISMATCH；null/其他→依赖不可用 50003。
     */
    @Override
    public AcquireResult acquire(
            String key,
            String fingerprint,
            String ownerToken,
            Duration lockTtl
    ) {
        try {
            Long result = redisTemplate.execute(
                    ACQUIRE_SCRIPT,
                    List.of(key),
                    fingerprint,
                    ownerToken,
                    String.valueOf(lockTtl.toMillis())
            );
            if (result == null) {
                throw unavailable();
            }
            return switch (result.intValue()) {
                case 1 -> new AcquireResult(AcquireState.ACQUIRED, null);
                case 0 -> new AcquireResult(
                        AcquireState.COMPLETED,
                        completedResult(key, fingerprint).orElse(null)
                );
                case 2 -> new AcquireResult(AcquireState.IN_PROGRESS, null);
                case -2 -> new AcquireResult(AcquireState.FINGERPRINT_MISMATCH, null);
                default -> throw unavailable();
            };
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    /**
     * 读取已完成结果：只有当 status=COMPLETED、指纹一致且 result 非空时才返回结果 JSON，否则 empty。
     * 用于 COMPLETED 重放与 IN_PROGRESS 轮询等待两条路径。
     */
    @Override
    public Optional<String> completedResult(String key, String fingerprint) {
        try {
            Map<Object, Object> values = redisTemplate.opsForHash().entries(key);
            String status = stringValue(values.get(STATUS));
            String storedFingerprint = stringValue(values.get(FINGERPRINT));
            String resultJson = stringValue(values.get(RESULT));
            if (COMPLETED.equals(status)
                    && fingerprint.equals(storedFingerprint)
                    && resultJson != null) {
                return Optional.of(resultJson);
            }
            return Optional.empty();
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    /** 标记完成并缓存结果（COMPLETE_SCRIPT）：仅持有者且仍为 IN_PROGRESS 时成功返回 true，并按结果 ttl 设置过期。 */
    @Override
    public boolean complete(String key, String ownerToken, String resultJson, Duration ttl) {
        try {
            Long completed = redisTemplate.execute(
                    COMPLETE_SCRIPT,
                    List.of(key),
                    ownerToken,
                    resultJson,
                    String.valueOf(ttl.toMillis())
            );
            return completed != null && completed == 1L;
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    /** 续租处理中锁（RENEW_SCRIPT）：仅持有者且仍为 IN_PROGRESS 时把过期时间重置为 lockTtl，返回是否成功。 */
    @Override
    public boolean renew(String key, String ownerToken, Duration lockTtl) {
        try {
            Long renewed = redisTemplate.execute(
                    RENEW_SCRIPT,
                    List.of(key),
                    ownerToken,
                    String.valueOf(lockTtl.toMillis())
            );
            return renewed != null && renewed == 1L;
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    /** 释放处理中锁（RELEASE_SCRIPT）：仅持有者本人能删除幂等键（业务失败时调用，不缓存失败结果）。 */
    @Override
    public void release(String key, String ownerToken) {
        try {
            redisTemplate.execute(RELEASE_SCRIPT, List.of(key), ownerToken);
        } catch (DataAccessException e) {
            throw unavailable();
        }
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    /** 统一构造依赖不可用异常：业务码 AUTH_IDEMPOTENCY_UNAVAILABLE（50003，HTTP 503，可重试）。 */
    private BizException unavailable() {
        return new BizException(
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode(),
                ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getMessage()
        );
    }
}

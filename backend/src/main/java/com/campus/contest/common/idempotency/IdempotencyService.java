package com.campus.contest.common.idempotency;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 带用户或会话作用域的幂等执行入口（持久化事务的配套能力：同一 Idempotency-Key 的写请求最多生效一次）。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>实现类：{@link RedisIdempotencyService}（Redis 存储 IN_PROGRESS / COMPLETED 状态与结果 JSON）。</li>
 *   <li>调用方：EP-004 个人档案修改（ProfileServiceImpl）、EP-007 用户状态/角色、EP-074/075/078 角色与授权（RoleServiceImpl / UserAccessServiceImpl）等写接口。</li>
 *   <li>语义：以「scope（USER/SESSION 作用域的 principalId）+ operation + idempotencyKey」定位幂等键，
 *       以 request 的 SHA-256 指纹识别“同键不同内容”；首次请求执行 action 并缓存结果，重放相同内容直接返回缓存结果不重复执行；
 *       同键不同内容返回冲突（IDEMPOTENCY_CONFLICT）。</li>
 *   <li>注意：幂等记录保存在 Redis，而业务写库在 MySQL 事务中完成；MySQL 事务不包含 Redis，
 *       action 抛异常时释放处理中锁，允许调用方用同一 Key 修正后重试。</li>
 * </ul>
 */
public interface IdempotencyService {

    /**
     * 幂等执行一次写操作（默认处理中锁 30 秒、不续租）。
     * @param scope          幂等作用域（用户或会话）
     * @param operation      稳定操作名（如 USER_PROFILE_UPDATE / ROLE_CREATE）
     * @param idempotencyKey 客户端传入的 Idempotency-Key（≤64 字符）
     * @param request        请求体对象，用于计算内容指纹
     * @param ttl            结果缓存时长；null 时默认 24 小时
     * @param resultType     返回值类型（用于反序列化缓存结果）
     * @param action         真正的业务动作（通常内部包裹 MySQL 事务）
     */

    <T> T execute(
            IdempotencyScope scope,
            String operation,
            String idempotencyKey,
            Object request,
            Duration ttl,
            Class<T> resultType,
            Supplier<T> action
    );

    /**
     * 允许长耗时操作指定处理中锁和续租间隔；未实现的替身保持原行为即可。
     */
    default <T> T execute(
            IdempotencyScope scope,
            String operation,
            String idempotencyKey,
            Object request,
            Duration ttl,
            IdempotencyExecutionOptions executionOptions,
            Class<T> resultType,
            Supplier<T> action
    ) {
        return execute(scope, operation, idempotencyKey, request, ttl, resultType, action);
    }
}

package com.campus.contest.common.idempotency;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 带用户或会话作用域的幂等执行入口。
 */
public interface IdempotencyService {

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

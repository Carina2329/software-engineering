package com.campus.contest.common.idempotency;

import java.time.Duration;

/**
 * 单次幂等执行的处理中锁选项。
 *
 * @param lockTtl        处理中锁有效期
 * @param renewalInterval 自动续租间隔；为 null 表示不续租
 */
public record IdempotencyExecutionOptions(
        Duration lockTtl,
        Duration renewalInterval
) {
}

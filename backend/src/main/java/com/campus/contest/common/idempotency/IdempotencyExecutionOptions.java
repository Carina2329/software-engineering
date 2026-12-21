package com.campus.contest.common.idempotency;

import java.time.Duration;

/**
 * 单次幂等执行的处理中锁选项（用于导出 Excel 等耗时超过默认 30 秒锁的操作）。
 *
 * @param lockTtl        处理中锁有效期（必须大于 0）
 * @param renewalInterval 自动续租间隔；为 null 表示不续租；非空时必须大于 0 且小于 lockTtl
 */
public record IdempotencyExecutionOptions(
        Duration lockTtl,
        Duration renewalInterval
) {
}

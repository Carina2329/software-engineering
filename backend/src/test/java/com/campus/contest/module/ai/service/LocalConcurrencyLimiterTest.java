package com.campus.contest.module.ai.service;

import com.campus.contest.ai.config.AiProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 并发闸的排队预算测试：许可耗尽时按剩余预算等待，超时立即失败以便触发降级。
 */
class LocalConcurrencyLimiterTest {

    @Test
    void acquire_fails_after_remaining_budget_is_exhausted() {
        AiProperties properties = mock(AiProperties.class);
        when(properties.getGlobalConcurrency()).thenReturn(1);
        when(properties.getQueueTimeout()).thenReturn(Duration.ofMillis(150));
        LocalConcurrencyLimiter limiter = new LocalConcurrencyLimiter(properties);

        assertThat(limiter.tryAcquire()).isTrue();
        long start = System.currentTimeMillis();
        boolean second = limiter.tryAcquire(80);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(second).isFalse();
        assertThat(elapsed).isGreaterThanOrEqualTo(70);
        assertThat(limiter.queueTimeoutMillis()).isEqualTo(150);

        limiter.release();
        assertThat(limiter.tryAcquire(50)).isTrue();
        limiter.release();
    }

    @Test
    void zero_budget_does_not_wait() {
        AiProperties properties = mock(AiProperties.class);
        when(properties.getGlobalConcurrency()).thenReturn(1);
        when(properties.getQueueTimeout()).thenReturn(Duration.ofSeconds(15));
        LocalConcurrencyLimiter limiter = new LocalConcurrencyLimiter(properties);

        assertThat(limiter.tryAcquire()).isTrue();
        long start = System.currentTimeMillis();
        assertThat(limiter.tryAcquire(0)).isFalse();
        assertThat(System.currentTimeMillis() - start).isLessThan(100);
        limiter.release();
    }

    @Test
    void zero_or_negative_budget_never_acquires_even_when_permit_is_available() {
        AiProperties properties = mock(AiProperties.class);
        when(properties.getGlobalConcurrency()).thenReturn(1);
        when(properties.getQueueTimeout()).thenReturn(Duration.ofSeconds(15));
        LocalConcurrencyLimiter limiter = new LocalConcurrencyLimiter(properties);

        assertThat(limiter.tryAcquire()).isTrue();
        limiter.release();
        assertThat(limiter.availablePermits()).isEqualTo(1);

        // 预算耗尽时即使许可刚被释放，也不能再抢占，否则入队超时降级会被绕过。
        assertThat(limiter.tryAcquire(0)).isFalse();
        assertThat(limiter.tryAcquire(-1)).isFalse();
        assertThat(limiter.availablePermits()).isEqualTo(1);
    }
}

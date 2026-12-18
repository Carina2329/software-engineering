package com.campus.contest.module.ai.service;

import com.campus.contest.ai.config.AiProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * v1 单实例本地并发闸。多实例部署前必须改用 vLLM --max-num-seqs 或
 * Redis 全局租约；JVM Semaphore 跨实例无效。
 */
@Component
public class LocalConcurrencyLimiter {

    private final Semaphore semaphore;
    private final Duration queueTimeout;

    public LocalConcurrencyLimiter(AiProperties properties) {
        int permits = Math.max(1, properties.getGlobalConcurrency());
        this.semaphore = new Semaphore(permits, true);
        this.queueTimeout = properties.getQueueTimeout() == null
                ? Duration.ofSeconds(15)
                : properties.getQueueTimeout();
    }

    public boolean tryAcquire() {
        return tryAcquire(queueTimeout.toMillis());
    }

    /**
     * 按剩余排队预算获取并发许可；预算耗尽立即返回 false，保证 15 秒排队降级可触发。
     */
    public boolean tryAcquire(long timeoutMillis) {
        if (timeoutMillis <= 0) {
            return semaphore.tryAcquire();
        }
        try {
            return semaphore.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public long queueTimeoutMillis() {
        return queueTimeout.toMillis();
    }

    public void release() {
        semaphore.release();
    }

    public int availablePermits() {
        return semaphore.availablePermits();
    }
}

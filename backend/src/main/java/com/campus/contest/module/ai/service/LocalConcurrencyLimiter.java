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

    /** 公平信号量，许可数即本实例允许同时进入 AI 编排的请求数。 */
    private final Semaphore semaphore;
    /** 排队等待许可的最大时长，超出即视为并发已满并触发降级。 */
    private final Duration queueTimeout;

    /**
     * 按配置初始化并发闸。
     *
     * <p>许可数取 {@code globalConcurrency} 且至少为 1，防止配置为 0 或负数时永远
     * 无法获取；使用公平模式避免请求长期饥饿；未配置排队超时时默认 15 秒。</p>
     */
    public LocalConcurrencyLimiter(AiProperties properties) {
        // 许可数至少为 1，防止配置为 0 或负数导致永远无法获取。
        int permits = Math.max(1, properties.getGlobalConcurrency());
        // 创建公平信号量，许可数即本实例最大并发数。
        this.semaphore = new Semaphore(permits, true);
        // 未配置排队超时时默认 15 秒，否则使用配置值。
        this.queueTimeout = properties.getQueueTimeout() == null
                ? Duration.ofSeconds(15)
                : properties.getQueueTimeout();
    }

    /** 使用配置的排队超时时间尝试获取一个并发许可。 */
    public boolean tryAcquire() {
        // 用配置的排队超时毫秒数调用带超时的获取逻辑。
        return tryAcquire(queueTimeout.toMillis());
    }

    /**
     * 按剩余排队预算获取并发许可；预算已耗尽（<=0）立即失败，不再尝试抢占刚释放的许可，
     * 保证入队 15 秒降级一定可触发。
     */
    public boolean tryAcquire(long timeoutMillis) {
        // 剩余预算耗尽时直接失败，不再尝试抢占刚释放的许可。
        if (timeoutMillis <= 0) {
            return false;
        }
        // 在给定毫秒内尝试获取一个许可。
        try {
            // 超时内获取成功返回 true，否则返回 false。
            return semaphore.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            // 线程被中断时恢复中断标记，交由上层感知。
            Thread.currentThread().interrupt();
            // 中断场景视为获取失败。
            return false;
        }
    }

    /** 返回配置的排队超时毫秒数，供编排层计算剩余预算。 */
    public long queueTimeoutMillis() {
        // 把配置的排队超时转成毫秒返回，供编排层计算剩余预算。
        return queueTimeout.toMillis();
    }

    /** 释放一个并发许可；调用方必须在获取成功后的 finally 中释放，避免许可泄漏。 */
    public void release() {
        // 归还一个许可，让等待中的请求可以继续进入。
        semaphore.release();
    }

    /** 当前剩余可用许可数，主要用于监控与测试断言。 */
    public int availablePermits() {
        // 返回当前剩余可用许可数。
        return semaphore.availablePermits();
    }
}

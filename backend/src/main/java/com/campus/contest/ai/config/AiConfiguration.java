package com.campus.contest.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 助手专用线程池，避免模型调用与知识库入库占用公共请求线程。
 * 使用 DelegatingSecurityContextExecutorService 把用户认证上下文带入异步线程，
 * 工具与业务服务仍按当前登录用户做权限校验。
 *
 * <p>线程数与队列均有界：队列满后直接拒绝，由 SSE 服务立即降级，
 * 避免无界排队导致 15 秒排队超时永远不触发。</p>
 */
@Configuration
public class AiConfiguration {

    private static final int WORKER_THREADS = 4;
    private static final int QUEUE_CAPACITY = 32;

    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiExecutor() {
        AtomicInteger counter = new AtomicInteger();
        ThreadPoolExecutor delegate = new ThreadPoolExecutor(
                WORKER_THREADS,
                WORKER_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "ai-assistant-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
        delegate.prestartAllCoreThreads();
        return new DelegatingSecurityContextExecutorService(delegate);
    }

    /**
     * 队列等待超时调度器：任务入队 15 秒仍未获得执行机会时，由调度线程直接降级，
     * 避免请求要等到任务出队后才触发降级。
     */
    @Bean(destroyMethod = "shutdownNow")
    public ScheduledExecutorService aiQueueTimeoutScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ai-queue-timeout");
            thread.setDaemon(true);
            return thread;
        });
    }
}

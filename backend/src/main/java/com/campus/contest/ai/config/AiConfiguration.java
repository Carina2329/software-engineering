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

    /** 工作线程数固定为 4，限制同时执行的大模型/入库任务数量，保护下游模型服务。 */
    private static final int WORKER_THREADS = 4;
    /** 等待队列容量上限 32；队列满后由 AbortPolicy 直接拒绝，触发 SSE 层即时降级。 */
    private static final int QUEUE_CAPACITY = 32;

    /**
     * 创建 AI 助手专用执行器。
     *
     * <p>内部是有界 ThreadPoolExecutor：固定 4 个核心线程、有界阻塞队列、拒绝策略为
     * AbortPolicy，线程命名为 ai-assistant-N 且为守护线程；启动时预热全部核心线程。
     * 外层用 {@link DelegatingSecurityContextExecutorService} 包装，把提交任务的
     * Spring Security 认证上下文传播到工作线程，使工具调用仍按当前登录用户校验权限。
     * Bean 销毁时调用 shutdown 平滑关闭。</p>
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiExecutor() {
        // 线程编号计数器，用来生成 ai-assistant-1、ai-assistant-2 这样的线程名
        AtomicInteger counter = new AtomicInteger();
        // 创建有界线程池作为实际执行器
        ThreadPoolExecutor delegate = new ThreadPoolExecutor(
                // 核心线程数固定为 4
                WORKER_THREADS,
                // 最大线程数同样为 4，即固定大小线程池
                WORKER_THREADS,
                // 非核心线程空闲存活时间，固定线程池用不到，设为 0
                0L,
                // 空闲时间单位：毫秒
                TimeUnit.MILLISECONDS,
                // 有界等待队列，容量 32，防止任务无界堆积
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                // 自定义线程工厂：给线程命名并设为守护线程
                runnable -> {
                    // 创建线程，名字带自增序号方便排查问题
                    Thread thread = new Thread(runnable, "ai-assistant-" + counter.incrementAndGet());
                    // 设为守护线程，避免阻止 JVM 退出
                    thread.setDaemon(true);
                    // 返回创建好的线程
                    return thread;
                },
                // 队列满时直接拒绝任务，由 SSE 层立即降级
                new ThreadPoolExecutor.AbortPolicy()
        );
        // 启动时预热全部核心线程，减少首个任务的启动开销
        delegate.prestartAllCoreThreads();
        // 用安全上下文委托包装，把提交任务的登录用户上下文传播到工作线程
        return new DelegatingSecurityContextExecutorService(delegate);
    }

    /**
     * 队列等待超时调度器：任务入队 15 秒仍未获得执行机会时，由调度线程直接降级，
     * 避免请求要等到任务出队后才触发降级。
     */
    @Bean(destroyMethod = "shutdownNow")
    public ScheduledExecutorService aiQueueTimeoutScheduler() {
        // 创建单线程定时调度器，用于检查排队超时
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            // 创建调度线程并命名为 ai-queue-timeout，便于日志中识别
            Thread thread = new Thread(runnable, "ai-queue-timeout");
            // 设为守护线程，避免阻止 JVM 退出
            thread.setDaemon(true);
            // 返回创建好的线程
            return thread;
        });
    }
}

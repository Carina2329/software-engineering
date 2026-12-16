package com.campus.contest.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 助手专用线程池，避免模型调用与知识库入库占用公共请求线程。
 * 使用 DelegatingSecurityContextExecutorService 把用户认证上下文带入异步线程，
 * 工具与业务服务仍按当前登录用户做权限校验。
 */
@Configuration
public class AiConfiguration {

    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiExecutor() {
        AtomicInteger counter = new AtomicInteger();
        ExecutorService delegate = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "ai-assistant-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        return new DelegatingSecurityContextExecutorService(delegate);
    }
}

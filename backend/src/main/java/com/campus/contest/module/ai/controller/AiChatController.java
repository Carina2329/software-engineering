package com.campus.contest.module.ai.controller;

import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.service.AiChatStreamService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * EP-125：AI 规则与报名助手问答（SSE）。
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiChatController {

    /** SSE 连接超时时间（毫秒），2 分钟；超时后主动 complete 关闭连接。 */
    private static final long SSE_TIMEOUT_MS = 120_000L;

    private final AiChatStreamService streamService;

    /**
     * 接收用户提问并以 SSE 流式返回 AI 助手回答。
     *
     * <p>只要求已登录即可访问，具体频控、并发控制和降级由 {@link AiChatStreamService} 负责。
     * 创建 SseEmitter 后注册超时回调主动结束流，再把 emitter 交给流服务异步写入，
     * 请求线程立即返回 emitter 交由 Spring MVC 保持连接。</p>
     *
     * @param request 问答请求体，包含问题文本与可选上下文
     * @return SSE 事件发射器
     */
    @PostMapping("/chat")
    @PreAuthorize("isAuthenticated()")
    public SseEmitter chat(@RequestBody AiChatRequest request) {
        // 创建 SSE 发射器并设置 2 分钟超时
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        // 超时后主动 complete 关闭连接，避免连接一直挂着
        emitter.onTimeout(emitter::complete);
        // 把请求和 emitter 交给流服务，由它在异步线程里写入 SSE 事件
        streamService.stream(request, emitter);
        // 立即把 emitter 返回给 Spring MVC 保持长连接，请求线程随即释放
        return emitter;
    }
}

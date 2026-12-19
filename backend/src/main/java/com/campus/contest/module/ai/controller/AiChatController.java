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

    private static final long SSE_TIMEOUT_MS = 120_000L;

    private final AiChatStreamService streamService;

    @PostMapping("/chat")
    @PreAuthorize("isAuthenticated()")
    public SseEmitter chat(@RequestBody AiChatRequest request) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitter.onTimeout(emitter::complete);
        streamService.stream(request, emitter);
        return emitter;
    }
}

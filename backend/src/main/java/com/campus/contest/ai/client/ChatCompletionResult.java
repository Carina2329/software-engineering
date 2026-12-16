package com.campus.contest.ai.client;

import java.util.List;

public record ChatCompletionResult(
        String content,
        List<ToolCall> toolCalls,
        int promptTokens,
        int completionTokens,
        long latencyMs,
        String finishReason
) {

    public ChatCompletionResult(String content, int promptTokens, int completionTokens, long latencyMs) {
        this(content, List.of(), promptTokens, completionTokens, latencyMs, "stop");
    }

    public boolean hasContent() {
        return content != null && !content.isBlank();
    }
}

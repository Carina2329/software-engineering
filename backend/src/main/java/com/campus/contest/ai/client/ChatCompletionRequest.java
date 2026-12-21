package com.campus.contest.ai.client;

import java.util.List;
import java.util.Map;

public record ChatCompletionRequest(
        List<ChatMessage> messages,
        String jsonSchemaName,
        Map<String, Object> jsonSchema,
        List<Map<String, Object>> tools,
        double temperature,
        int maxTokens,
        Object toolChoice
) {

    public ChatCompletionRequest(
            List<ChatMessage> messages,
            String jsonSchemaName,
            Map<String, Object> jsonSchema,
            List<Map<String, Object>> tools,
            double temperature,
            int maxTokens
    ) {
        this(messages, jsonSchemaName, jsonSchema, tools, temperature, maxTokens, null);
    }

    public ChatCompletionRequest(List<ChatMessage> messages) {
        this(messages, null, null, List.of(), 0.1, 800, null);
    }
}

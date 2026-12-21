package com.campus.contest.ai.client;

import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容 /chat/completions 的一次调用请求参数。
 *
 * <p>把消息列表、采样参数、结构化输出 schema 与工具定义打包为输入，
 * 由 {@link ChatModelClient} 的具体实现负责序列化为协议请求体。
 * 使用 record 保证参数在传递过程中不可变。</p>
 *
 * @param messages       按时间顺序排列的对话消息
 * @param jsonSchemaName 结构化输出 schema 名称；需与 jsonSchema 同时非空才启用 json_schema 模式
 * @param jsonSchema     结构化输出的 JSON Schema 定义；为 null 时不启用结构化输出
 * @param tools          以 OpenAI function 格式声明的可用工具列表，空列表表示不使用工具
 * @param temperature    采样温度，值越小输出越确定
 * @param maxTokens      单次响应允许生成的最大 token 数
 * @param toolChoice     工具选择策略；为 null 时由客户端默认使用 auto
 */
public record ChatCompletionRequest(
        List<ChatMessage> messages,
        String jsonSchemaName,
        Map<String, Object> jsonSchema,
        List<Map<String, Object>> tools,
        double temperature,
        int maxTokens,
        Object toolChoice
) {

    /**
     * 不指定工具选择策略的便捷构造，toolChoice 固定为 null（由服务端默认 auto）。
     */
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

    /**
     * 仅传消息列表的默认构造：不启用结构化 schema 与工具，温度 0.1、最多 800 tokens。
     * 适用于普通文本问答场景。
     */
    public ChatCompletionRequest(List<ChatMessage> messages) {
        this(messages, null, null, List.of(), 0.1, 800, null);
    }
}

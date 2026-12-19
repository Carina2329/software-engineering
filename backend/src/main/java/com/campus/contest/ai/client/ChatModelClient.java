package com.campus.contest.ai.client;

/**
 * 创作模型客户端抽象。v1 通过 OpenAI 兼容 /v1/chat/completions 调用 vLLM，
 * 测试可替换为确定性桩实现。
 */
public interface ChatModelClient {

    ChatCompletionResult complete(ChatCompletionRequest request);
}

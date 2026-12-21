package com.campus.contest.ai.client;

/**
 * 创作模型客户端抽象。v1 通过 OpenAI 兼容 /v1/chat/completions 调用 vLLM，
 * 测试可替换为确定性桩实现。
 */
public interface ChatModelClient {

    /**
     * 发起一次非流式聊天补全调用。
     *
     * <p>实现应把网络、HTTP 非 2xx、响应结构异常等统一转换为 AI 服务不可用异常
     * （错误码 50001），由上层编排决定降级策略。</p>
     *
     * @param request 本次调用参数
     * @return 解析后的模型响应
     */
    ChatCompletionResult complete(ChatCompletionRequest request);
}

package com.campus.contest.ai.client;

import java.util.List;

/**
 * OpenAI 兼容 /chat/completions 的解析结果。
 *
 * <p>同时承载正文、工具调用与用量/耗时统计，供编排层判断是否需要继续
 * 执行工具往返以及写入调用日志。</p>
 *
 * @param content          模型返回的文本内容；仅返回工具调用时可能为 null
 * @param toolCalls        模型请求执行的工具调用列表，无调用时为空列表
 * @param promptTokens     输入 token 数，响应缺失该字段时为 0
 * @param completionTokens 输出 token 数，响应缺失该字段时为 0
 * @param latencyMs        从发起请求到收到响应并解析完成的耗时（毫秒）
 * @param finishReason     模型给出的结束原因，响应缺失时为 stop
 */
public record ChatCompletionResult(
        String content,
        List<ToolCall> toolCalls,
        int promptTokens,
        int completionTokens,
        long latencyMs,
        String finishReason
) {

    /**
     * 纯文本响应的便捷构造：工具调用列表固定为空，结束原因固定为 stop。
     */
    public ChatCompletionResult(String content, int promptTokens, int completionTokens, long latencyMs) {
        this(content, List.of(), promptTokens, completionTokens, latencyMs, "stop");
    }

    /**
     * 判断正文是否非空（null 或纯空白都视为没有正文）。
     */
    public boolean hasContent() {
        return content != null && !content.isBlank();
    }
}

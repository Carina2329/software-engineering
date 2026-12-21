package com.campus.contest.ai.client;

import java.util.List;

/**
 * OpenAI 兼容聊天消息。除普通文本外，支持 assistant tool_calls 与 tool 结果消息，
 * 用于真实 Function Calling 往返。
 *
 * @param role       消息角色，如 system / user / assistant / tool
 * @param content    消息文本内容，工具调用消息中可为 null
 * @param toolCalls  assistant 请求调用的工具列表，普通消息为空列表
 * @param toolCallId tool 角色消息对应的调用 ID，其他角色为 null
 */
public record ChatMessage(
        String role,
        String content,
        List<ToolCall> toolCalls,
        String toolCallId
) {

    /**
     * 紧凑构造：把 toolCalls 归一化为不可变列表，避免下游出现 null 判断。
     */
    public ChatMessage {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /**
     * 普通文本消息的便捷构造：不带工具调用，也不关联 tool_call_id。
     */
    public ChatMessage(String role, String content) {
        this(role, content, List.of(), null);
    }

    /**
     * 构造 assistant 的工具调用消息：content 为 null，仅携带模型给出的 toolCalls。
     */
    public static ChatMessage assistantToolCalls(List<ToolCall> toolCalls) {
        return new ChatMessage("assistant", null, toolCalls, null);
    }

    /**
     * 构造 tool 角色的工具执行结果消息，通过 toolCallId 与对应的 assistant 调用关联。
     */
    public static ChatMessage toolResult(String toolCallId, String content) {
        return new ChatMessage("tool", content, List.of(), toolCallId);
    }

    /**
     * 判断当前消息是否携带工具调用。
     */
    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}

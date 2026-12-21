package com.campus.contest.ai.client;

/**
 * 模型发起的一次函数（工具）调用。
 *
 * <p>id 用于把 assistant 的 tool_calls 与后续 tool 结果消息配对；
 * arguments 保持模型返回的原始 JSON 字符串，不在客户端预先解析，
 * 由工具执行层自行解析并校验。</p>
 *
 * @param id        本次调用的唯一标识
 * @param name      被调用的工具名称
 * @param arguments 工具参数的 JSON 字符串
 */
public record ToolCall(String id, String name, String arguments) {
}

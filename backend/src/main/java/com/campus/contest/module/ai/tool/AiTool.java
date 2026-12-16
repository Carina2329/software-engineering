package com.campus.contest.module.ai.tool;

/**
 * 只读 AI 工具。实现类必须从 Spring Security 上下文与后端服务获取权限与数据，
 * 不接受模型传入的 userId 或 SQL。
 */
public interface AiTool {

    String name();

    ToolResult execute(ToolRequest request);
}

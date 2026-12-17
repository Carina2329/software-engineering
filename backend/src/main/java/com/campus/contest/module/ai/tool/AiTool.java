package com.campus.contest.module.ai.tool;

import java.util.Map;

/**
 * 只读 AI 工具。实现类必须从 Spring Security 上下文与后端服务获取权限与数据，
 * 不接受模型传入的 userId 或 SQL。
 */
public interface AiTool {

    String name();

    ToolResult execute(ToolRequest request);

    /**
     * 允许模型通过 OpenAI tools 调用的只读工具定义。默认不暴露给模型，
     * 由后端按意图确定性调用。
     */
    default Map<String, Object> modelDefinition() {
        return null;
    }
}

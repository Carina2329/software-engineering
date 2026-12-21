package com.campus.contest.module.ai.tool;

import java.util.Map;

/**
 * 只读 AI 工具。实现类必须从 Spring Security 上下文与后端服务获取权限与数据，
 * 不接受模型传入的 userId 或 SQL。
 */
public interface AiTool {

    /** 工具的唯一名称，供注册表按名分发以及模型 tools 定义引用，全局不可重复。 */
    String name();

    /**
     * 执行只读查询并返回事实键值。
     *
     * <p>实现必须从认证上下文与后端服务读取权限和业务数据，忽略任何外部传入的
     * 用户身份；入参非法时可抛 {@link IllegalArgumentException}，权限不足或业务
     * 校验失败可抛业务异常，由上层决定是降级还是提示用户。</p>
     */
    ToolResult execute(ToolRequest request);

    /**
     * 允许模型通过 OpenAI tools 调用的只读工具定义。默认不暴露给模型，
     * 由后端按意图确定性调用。
     */
    default Map<String, Object> modelDefinition() {
        return null;
    }
}

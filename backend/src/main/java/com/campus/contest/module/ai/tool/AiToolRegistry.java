package com.campus.contest.module.ai.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务端硬编码工具注册表。未知工具名直接拒绝，不动态发现。
 */
@Component
@RequiredArgsConstructor
public class AiToolRegistry {

    private final List<AiTool> tools;

    public ToolResult execute(String name, ToolRequest request) {
        for (AiTool tool : tools) {
            if (tool.name().equals(name)) {
                return tool.execute(request);
            }
        }
        throw new IllegalArgumentException("未知 AI 工具: " + name);
    }

    public Map<String, AiTool> all() {
        Map<String, AiTool> result = new LinkedHashMap<>();
        for (AiTool tool : tools) {
            result.put(tool.name(), tool);
        }
        return result;
    }
}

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

    /** 由 Spring 注入的全部工具实现，按名称线性匹配，不依赖动态发现或反射。 */
    private final List<AiTool> tools;

    /**
     * 按名称分发并执行工具。
     *
     * <p>只允许执行已注册的后端工具，未知名称直接抛 {@link IllegalArgumentException}，
     * 防止模型或调用方传入任意工具名触发未授权行为；工具自身抛出的异常原样向上传播。</p>
     */
    public ToolResult execute(String name, ToolRequest request) {
        // 遍历 Spring 注入的全部工具，按名称线性匹配。
        for (AiTool tool : tools) {
            // 名称一致时执行该工具并返回结果。
            if (tool.name().equals(name)) {
                return tool.execute(request);
            }
        }
        // 所有工具都未匹配到，拒绝未知工具名。
        throw new IllegalArgumentException("未知 AI 工具: " + name);
    }

    /** 返回按注册顺序排列的工具名到实现的映射，使用 LinkedHashMap 保持顺序稳定。 */
    public Map<String, AiTool> all() {
        // 用 LinkedHashMap 保持与注册顺序一致的映射。
        Map<String, AiTool> result = new LinkedHashMap<>();
        // 逐个把工具名与实现放入映射。
        for (AiTool tool : tools) {
            result.put(tool.name(), tool);
        }
        // 返回按注册顺序排列的映射。
        return result;
    }
}

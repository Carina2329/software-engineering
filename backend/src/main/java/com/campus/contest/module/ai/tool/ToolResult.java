package com.campus.contest.module.ai.tool;

import com.campus.contest.module.ai.service.EligibilityVerdict;

import java.util.Map;

/**
 * AI 工具执行结果。
 *
 * <p>facts 是工具从后端服务读取并整理出的事实键值，后续会与资格结论 facts 合并，
 * 供模型引用、覆盖校验与落库调试；verdict 仅在资格类工具中返回，由后端确定性
 * 生成，模型不得改写。</p>
 *
 * @param toolName 产生该结果的工具名称
 * @param facts    工具查询得到的事实键值，保持插入顺序
 * @param verdict  资格确定性结论，非资格类工具为 null
 */
public record ToolResult(
        String toolName,
        Map<String, Object> facts,
        EligibilityVerdict verdict
) {

    /** 不带资格结论的便捷构造，用于非资格类只读工具。 */
    public ToolResult(String toolName, Map<String, Object> facts) {
        this(toolName, facts, null);
    }
}

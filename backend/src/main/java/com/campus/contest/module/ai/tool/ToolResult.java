package com.campus.contest.module.ai.tool;

import com.campus.contest.module.ai.service.EligibilityVerdict;

import java.util.Map;

public record ToolResult(
        String toolName,
        Map<String, Object> facts,
        EligibilityVerdict verdict
) {

    public ToolResult(String toolName, Map<String, Object> facts) {
        this(toolName, facts, null);
    }
}

package com.campus.contest.module.ai.tool;

public record ToolRequest(
        Long editionId,
        Long teamId,
        String message
) {
}

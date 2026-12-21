package com.campus.contest.module.ai.tool;

/**
 * AI 工具调用的统一入参。
 *
 * <p>只携带对话上下文中的届次、可选队伍与用户原始问题，不包含用户身份或 SQL 等
 * 可注入内容；当前用户与权限始终由工具内部从认证上下文和服务端服务获取。</p>
 *
 * @param editionId 对话上下文中的比赛届次 ID，可为 null 表示未指定
 * @param teamId    用户显式指定的队伍 ID，可为 null 表示按用户身份自动解析
 * @param message   用户原始问题文本，用于识别是否在问截止/补报等口径
 */
public record ToolRequest(
        Long editionId,
        Long teamId,
        String message
) {
}

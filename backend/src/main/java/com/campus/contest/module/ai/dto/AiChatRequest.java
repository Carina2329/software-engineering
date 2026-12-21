package com.campus.contest.module.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * AI 助手问答接口的请求体。
 *
 * <p>忽略未知字段以兼容前端扩展；所有字段均由服务层做非空与归属校验，
 * 前端传入的 ID 只作为查询提示，不作为越权依据。</p>
 *
 * @param message        用户提问文本
 * @param conversationId 可选会话标识，用于关联多轮对话
 * @param editionId      可选当前上下文届次 ID
 * @param teamId         可选当前上下文队伍 ID
 * @param entry          可选入口标识，区分用户从哪个页面发起提问
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiChatRequest(
        String message,
        @JsonProperty("conversation_id") String conversationId,
        @JsonProperty("edition_id") Long editionId,
        @JsonProperty("team_id") Long teamId,
        String entry
) {
}

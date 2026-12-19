package com.campus.contest.module.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiChatRequest(
        String message,
        @JsonProperty("conversation_id") String conversationId,
        @JsonProperty("edition_id") Long editionId,
        @JsonProperty("team_id") Long teamId,
        String entry
) {
}

package com.campus.contest.module.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiChatRequest(
        String message,
        String conversationId,
        Long editionId,
        Long teamId,
        String entry
) {
}

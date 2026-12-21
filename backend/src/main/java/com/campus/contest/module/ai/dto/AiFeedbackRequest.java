package com.campus.contest.module.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiFeedbackRequest(
        String rating,
        String reason
) {
}

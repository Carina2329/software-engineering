package com.campus.contest.module.ai.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 资格确定性结论。由后端根据 checkCanRegister 结果生成，不允许模型改写。
 */
public record EligibilityVerdict(
        @JsonProperty("can_register") boolean canRegister,
        @JsonProperty("register_state") String registerState,
        String headline,
        @JsonProperty("blocking_reasons") List<String> blockingReasons,
        @JsonProperty("as_of") String asOf
) {
}

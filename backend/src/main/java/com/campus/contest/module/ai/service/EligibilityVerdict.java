package com.campus.contest.module.ai.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 资格确定性结论。由后端根据 checkCanRegister 结果与届次规则生成，不允许模型改写。
 *
 * <p>{@code conditions} 是本届报名条件的逐条快照（人数、跨校、学校认证、截止、名额），
 * 让「能不能报名」类问题能落到具体条件上，而不是只回一条 blocking_reason。</p>
 */
public record EligibilityVerdict(
        @JsonProperty("can_register") boolean canRegister,
        @JsonProperty("register_state") String registerState,
        String headline,
        @JsonProperty("blocking_reasons") List<String> blockingReasons,
        List<EligibilityCondition> conditions,
        @JsonProperty("as_of") String asOf
) {
}

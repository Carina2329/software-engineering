package com.campus.contest.module.ai.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 资格确定性结论。由后端根据 checkCanRegister 结果与届次规则生成，不允许模型改写。
 *
 * <p>{@code conditions} 是本届报名条件的逐条快照（人数、跨校、学校认证、截止、名额），
 * 让「能不能报名」类问题能落到具体条件上，而不是只回一条 blocking_reason。</p>
 *
 * @param canRegister     后端确定性结论：当前是否可以报名
 * @param registerState   报名状态枚举，例如可报名、截止已过、名额已满等
 * @param headline        面向用户的一句话结论标题，不可报名时带“当前不能报名：”前缀
 * @param blockingReasons 阻塞报名的原因码列表，可报名时为空列表
 * @param conditions      本届报名条件的逐条快照，无届次规则时为空列表
 * @param asOf            结论生成时间（带时区偏移的 ISO 文本），用于说明时效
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

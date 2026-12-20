package com.campus.contest.module.ai.service;

/**
 * 届次报名规则快照。由 {@code CheckCanRegisterTool} 从届次配置与当前用户读取，
 * 只用于拼出「报名条件清单」，不参与资格结论本身的计算（结论仍来自
 * {@code RegistrationEligibilityService.checkCanRegister}）。
 *
 * <p>字段为 null 表示该届次未配置或本次未取到，调用方不得据此推断为满足或不满足。</p>
 */
public record EditionRuleFacts(
        Integer minTeamSize,
        Integer maxTeamSize,
        Boolean crossSchoolAllowed,
        String registerDeadline,
        Integer memberCount,
        String schoolVerificationStatus,
        Boolean registrationOpen
) {
}

package com.campus.contest.module.ai.service;

/**
 * 届次报名规则快照。由 {@code CheckCanRegisterTool} 从届次配置与当前用户读取，
 * 只用于拼出「报名条件清单」，不参与资格结论本身的计算（结论仍来自
 * {@code RegistrationEligibilityService.checkCanRegister}）。
 *
 * <p>字段为 null 表示该届次未配置或本次未取到，调用方不得据此推断为满足或不满足。</p>
 *
 * @param minTeamSize              届次配置的最少队伍人数，未配置时为 null
 * @param maxTeamSize              届次配置（并按工具上限裁剪后）的最多队伍人数，未配置时为 null
 * @param crossSchoolAllowed       是否允许跨校组队，未配置时为 null
 * @param registerDeadline         报名截止时间的人类可读文本（北京时间），未配置时为 null
 * @param memberCount              当前队伍的有效成员人数，未取到时为 null
 * @param schoolVerificationStatus 当前用户的学校归属认证状态，未取到时为 null
 * @param registrationOpen         届次当前是否处于开放报名状态，未取到时为 null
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

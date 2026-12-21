package com.campus.contest.module.team.support.model;

/**
 * 报名资格检查上下文，携带队伍、届次、报名 ID 和检查模式。
 */
public record RegistrationEligibilityContext(
        Long teamId,
        Long editionId,
        Long registrationId,
        RegistrationCheckMode mode
) {
}

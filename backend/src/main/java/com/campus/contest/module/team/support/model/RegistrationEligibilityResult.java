package com.campus.contest.module.team.support.model;

/**
 * 报名资格检查结果，返回是否可报名、状态、原因及名额/资格关联信息。
 */
public record RegistrationEligibilityResult(
        boolean canRegister,
        String registerState,
        String reason,
        Long entryGrantId,
        Long quotaSchoolId,
        Long quotaId,
        Integer maxTeams,
        Integer usedTeams
) {
}

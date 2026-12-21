package com.campus.contest.module.team.support.service;

import com.campus.contest.module.team.support.model.RegistrationEligibilityContext;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;

/**
 * 报名资格校验服务接口，校验队伍状态、成员快照、查看范围和学校/赛道名额。
 */
public interface RegistrationEligibilityService {

    RegistrationEligibilityResult checkCanRegister(
            RegistrationEligibilityContext context
    );
}

package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 报名撤回结果，返回队伍、报名、状态和最新版本。
 */
public record TeamRegistrationWithdrawVO(
        @JsonProperty("team_id") String teamId,
        @JsonProperty("registration_id") String registrationId,
        String status,
        int version
) {
}

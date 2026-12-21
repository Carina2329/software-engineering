package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 报名提交结果，返回队伍/报名 ID、状态、版本、轮次和赛道信息。
 */
public record TeamRegistrationSubmitVO(
        @JsonProperty("team_id") String teamId,
        String status,
        int version,
        @JsonProperty("registration_id") String registrationId,
        @JsonProperty("round_no") int roundNo,
        @JsonProperty("track_id") String trackId,
        @JsonProperty("track_name") String trackName
) {
}

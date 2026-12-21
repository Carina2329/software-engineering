package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 报名审批结果，返回队伍状态、version、报名和赛道信息。
 */
public record TeamApprovalVO(
        @JsonProperty("team_id") String teamId,
        String status,
        int version,
        @JsonProperty("registration_id") String registrationId,
        @JsonProperty("track_id") String trackId,
        @JsonProperty("track_name") String trackName
) {
}

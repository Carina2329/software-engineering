package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 队伍分页项，包含队伍 ID、名称、编码、状态和成员数。
 */
public record TeamPageItemVO(
        String id,
        @JsonProperty("team_name") String teamName,
        @JsonProperty("team_code") String teamCode,
        String status,
        @JsonProperty("member_count") int memberCount
) {
}

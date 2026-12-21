package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 创建队伍结果，返回队伍 ID、队伍编码、初始状态和队长成员 ID。
 */
public record TeamCreateVO(
        String id,
        @JsonProperty("team_code") String teamCode,
        String status,
        @JsonProperty("leader_member_id") String leaderMemberId
) {
}

package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 教师工作台届次项，包含待审批数量和已指导队伍数量。
 */
public record TeacherWorkEditionItemVO(
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("contest_name") String contestName,
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("edition_name") String editionName,
        int year,
        @JsonProperty("edition_status") String editionStatus,
        @JsonProperty("pending_approval_count") int pendingApprovalCount,
        @JsonProperty("guided_team_count") int guidedTeamCount
) {
}

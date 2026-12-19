package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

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

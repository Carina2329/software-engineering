package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record StudentTeamItemVO(
        @JsonProperty("team_id") String teamId,
        @JsonProperty("team_name") String teamName,
        @JsonProperty("team_code") String teamCode,
        String status,
        @JsonProperty("member_count") int memberCount,
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("edition_name") String editionName,
        int year,
        @JsonProperty("edition_status") String editionStatus,
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("contest_name") String contestName,
        @JsonProperty("track_name") String trackName
) {
}

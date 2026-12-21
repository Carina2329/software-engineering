package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

public record WorkSubmissionItemVO(
        String id,
        @JsonProperty("team_id") String teamId,
        @JsonProperty("registration_id") String registrationId,
        @JsonProperty("version_no") int versionNo,
        String status,
        @JsonProperty("work_title") String workTitle,
        @JsonProperty("track_name") String trackName,
        @JsonProperty("content_summary") String contentSummary,
        @JsonProperty("submit_time") OffsetDateTime submitTime,
        @JsonProperty("updated_at") OffsetDateTime updatedAt
) {
}

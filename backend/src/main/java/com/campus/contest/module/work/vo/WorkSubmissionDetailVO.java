package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

public record WorkSubmissionDetailVO(
        String id,
        @JsonProperty("team_id") String teamId,
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("registration_id") String registrationId,
        @JsonProperty("version_no") int versionNo,
        String status,
        @JsonProperty("work_title") String workTitle,
        String summary,
        @JsonProperty("track_id_snapshot") String trackIdSnapshot,
        @JsonProperty("track_name_snapshot") String trackNameSnapshot,
        @JsonProperty("topic_mode_snapshot") String topicModeSnapshot,
        @JsonProperty("single_topic_title_snapshot") String singleTopicTitleSnapshot,
        @JsonProperty("single_topic_description_snapshot") String singleTopicDescriptionSnapshot,
        @JsonProperty("topic_id") String topicId,
        @JsonProperty("topic_code_snapshot") String topicCodeSnapshot,
        @JsonProperty("topic_name_snapshot") String topicNameSnapshot,
        @JsonProperty("topic_description_snapshot") String topicDescriptionSnapshot,
        @JsonProperty("project_name") String projectName,
        @JsonProperty("project_direction") String projectDirection,
        @JsonProperty("project_description") String projectDescription,
        @JsonProperty("tech_keywords") String techKeywords,
        @JsonProperty("innovation_summary") String innovationSummary,
        @JsonProperty("demo_video_url") String demoVideoUrl,
        @JsonProperty("git_repo_url") String gitRepoUrl,
        List<WorkFileVO> files,
        @JsonProperty("submit_time") OffsetDateTime submitTime,
        @JsonProperty("lock_time") OffsetDateTime lockTime,
        @JsonProperty("withdrawn_at") OffsetDateTime withdrawnAt,
        int version,
        @JsonProperty("can_edit") boolean canEdit,
        @JsonProperty("can_submit") boolean canSubmit,
        @JsonProperty("can_withdraw") boolean canWithdraw
) {
}

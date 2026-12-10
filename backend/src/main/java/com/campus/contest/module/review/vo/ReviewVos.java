package com.campus.contest.module.review.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;

public final class ReviewVos {
    private ReviewVos() {}

    public record RubricVO(
            String id,
            @JsonProperty("dimension_name") String dimensionName,
            String weight,
            @JsonProperty("score_range") String scoreRange,
            String description,
            @JsonProperty("sort_no") int sortNo,
            int version
    ) {}

    public record RubricVersionVO(
            String id,
            int version,
            @JsonProperty("rubric_version") int rubricVersion
    ) {}

    public record RubricDeleteVO(
            String id,
            boolean deleted,
            @JsonProperty("rubric_version") int rubricVersion
    ) {}

    public record AssignmentItemVO(
            String id,
            @JsonProperty("submission_id") String submissionId,
            @JsonProperty("reviewer_id") String reviewerId,
            String status,
            @JsonProperty("total_score") String totalScore,
            @JsonProperty("submitted_at") OffsetDateTime submittedAt,
            int version
    ) {}

    public record AssignmentPageVO(
            List<AssignmentItemVO> items,
            long total,
            int page,
            int size,
            @JsonProperty("has_more") boolean hasMore
    ) {}

    public record AssignmentCreateVO(
            @JsonProperty("assignment_ids") List<String> assignmentIds,
            @JsonProperty("created_count") int createdCount
    ) {}

    public record AvailableReviewerVO(
            @JsonProperty("reviewer_id") String reviewerId,
            @JsonProperty("reviewer_name") String reviewerName
    ) {}

    public record AvailableReviewerPageVO(List<AvailableReviewerVO> items) {}

    public record CancelVO(
            @JsonProperty("assignment_id") String assignmentId,
            String status,
            int version
    ) {}
}

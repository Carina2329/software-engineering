package com.campus.contest.module.review.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

public final class ReviewDtos {
    private ReviewDtos() {}

    @Data
    public static class RubricCreateRequest {
        @NotBlank @Size(max = 100)
        @JsonProperty("dimension_name")
        private String dimensionName;
        @NotBlank private String weight;
        @Size(max = 500) private String description;
        @NotNull @Min(1) @Max(10)
        @JsonProperty("sort_no")
        private Integer sortNo;
    }

    @Data
    public static class RubricUpdateRequest {
        @Size(max = 100)
        @JsonProperty("dimension_name")
        private String dimensionName;
        private String weight;
        @Size(max = 500) private String description;
        @Min(1) @Max(10)
        @JsonProperty("sort_no")
        private Integer sortNo;
        @NotNull private Integer version;
    }

    @Data
    public static class AssignmentCreateRequest {
        @NotBlank
        @JsonProperty("edition_id")
        private String editionId;
        @NotNull @Size(min = 1, max = 100)
        private List<@NotNull @Valid AssignmentItem> items;
    }

    @Data
    public static class AssignmentItem {
        @NotBlank
        @JsonProperty("submission_id")
        private String submissionId;
        @NotNull @Size(min = 1, max = 3)
        @JsonProperty("reviewer_ids")
        private List<@NotBlank String> reviewerIds;
    }

    @Data
    public static class CancelRequest {
        @NotNull @Min(0)
        private Integer version;
        @NotBlank @Size(max = 500)
        @JsonProperty("cancel_reason")
        private String cancelReason;
    }

    @Data
    public static class ScoreSaveRequest {
        @NotNull @Size(max = 10)
        private List<@NotNull @Valid ScoreItem> scores;
        @Size(max = 1000)
        private String comment;
        @NotNull @Min(0)
        private Integer version;
    }

    @Data
    public static class ScoreItem {
        @NotBlank
        @JsonProperty("rubric_id")
        private String rubricId;
        @NotNull
        @DecimalMin("0.00")
        @DecimalMax("100.00")
        @Digits(integer = 3, fraction = 2)
        private BigDecimal score;
        @Size(max = 500)
        private String comment;
    }

    @Data
    public static class ReviewSubmitRequest {
        @NotNull @Min(0)
        private Integer version;
    }
}

package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

public record RecommendationItemVO(
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("edition_name") String editionName,
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("contest_name") String contestName,
        @JsonProperty("series_code") String seriesCode,
        String level,
        String category,
        @JsonProperty("category_name") String categoryName,
        @JsonProperty("register_deadline") OffsetDateTime registerDeadline,
        @JsonProperty("registration_open") boolean registrationOpen,
        @JsonProperty("preliminarily_eligible") boolean preliminarilyEligible,
        String reason
) {
}

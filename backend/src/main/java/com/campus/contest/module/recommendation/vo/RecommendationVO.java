package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

public record RecommendationVO(
        @JsonProperty("preferred_category") PreferredCategoryVO preferredCategory,
        List<RecommendationItemVO> recommendations,
        @JsonProperty("generated_at") OffsetDateTime generatedAt
) {
}

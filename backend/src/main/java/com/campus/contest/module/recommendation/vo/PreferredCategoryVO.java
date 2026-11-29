package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record PreferredCategoryVO(
        String category,
        @JsonProperty("category_name") String categoryName,
        @JsonProperty("view_count") long viewCount,
        String reason
) {
}

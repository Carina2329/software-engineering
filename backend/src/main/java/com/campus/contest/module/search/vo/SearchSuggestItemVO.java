package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public record SearchSuggestItemVO(
        String type,
        @JsonProperty("business_id") String businessId,
        String text,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("contest_name") String contestName
) {
}

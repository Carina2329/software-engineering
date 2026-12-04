package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record SearchItemVO(
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("contest_name") String contestName,
        @JsonProperty("edition_name") String editionName,
        String category,
        @JsonProperty("category_name") String categoryName,
        String organizer,
        String level,
        String status,
        @JsonProperty("matched_editions") List<MatchedEditionVO> matchedEditions,
        SearchHighlightsVO highlights
) {
}

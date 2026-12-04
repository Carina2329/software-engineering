package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record SearchHighlightsVO(
        @JsonProperty("contest_name") List<HighlightSegmentVO> contestName,
        @JsonProperty("edition_name") List<HighlightSegmentVO> editionName,
        List<HighlightSegmentVO> intro
) {
}

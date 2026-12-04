package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record SearchResultVO(
        List<SearchItemVO> items,
        @JsonProperty("next_search_after") List<Object> nextSearchAfter
) {
}

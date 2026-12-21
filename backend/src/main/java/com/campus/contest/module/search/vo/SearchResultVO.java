package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * EP-119 返回结构。
 *
 * @param items           当前页竞赛卡片
 * @param nextSearchAfter [_score, edition_id]；没有更多结果时为 null
 */
public record SearchResultVO(
        List<SearchItemVO> items,
        @JsonProperty("next_search_after") List<Object> nextSearchAfter
) {
}

package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 搜索结果的固定高亮结构。
 *
 * <p>三个字段即使没有命中也要返回空数组，前端不需要判断字段是否存在。</p>
 */
public record SearchHighlightsVO(
        @JsonProperty("contest_name") List<HighlightSegmentVO> contestName,
        @JsonProperty("edition_name") List<HighlightSegmentVO> editionName,
        List<HighlightSegmentVO> intro
) {
}

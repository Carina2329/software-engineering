package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 正式搜索中的一张竞赛结果卡。
 *
 * <p>顶层展示一个竞赛，matchedEditions 保存本次命中的具体届次。</p>
 */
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

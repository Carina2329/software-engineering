package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 一张竞赛结果卡中被关键词命中的一个届次。
 *
 * @param editionId   届次 ID
 * @param editionName 届次名称
 */
public record MatchedEditionVO(
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("edition_name") String editionName
) {
}

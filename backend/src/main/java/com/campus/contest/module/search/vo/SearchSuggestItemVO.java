package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * EP-109 返回的一条联想项。
 *
 * <p>CONTEST 的 contestName 为 null 且不序列化；EDITION 必须包含所属竞赛名，
 * 用于区分不同竞赛下的同名届次。</p>
 */
public record SearchSuggestItemVO(
        String type,
        @JsonProperty("business_id") String businessId,
        String text,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("contest_name") String contestName
) {
}

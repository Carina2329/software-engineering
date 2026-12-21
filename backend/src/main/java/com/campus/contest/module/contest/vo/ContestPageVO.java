package com.campus.contest.module.contest.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** 竞赛系列分页响应；has_more 由总数和当前页计算，便于前端判断是否继续加载。 */
public record ContestPageVO(
        List<ContestItemVO> items,
        long total,
        int page,
        int size,
        @JsonProperty("has_more") boolean hasMore
) {
}

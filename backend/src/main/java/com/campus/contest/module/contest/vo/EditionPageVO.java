package com.campus.contest.module.contest.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** 届次分页响应；items 是当前页，has_more 控制前端是否显示加载更多。 */
public record EditionPageVO(
        List<EditionItemVO> items,
        long total,
        int page,
        int size,
        @JsonProperty("has_more") boolean hasMore
) {
}

package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 队伍分页响应，包含列表、总数、页码、页大小和是否还有下一页。
 */
public record TeamPageVO(
        List<TeamPageItemVO> items,
        long total,
        int page,
        int size,
        @JsonProperty("has_more") boolean hasMore
) {
}

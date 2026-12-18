package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * EP-010 操作日志分页响应。
 */
public record OperationLogPageVO(
        List<OperationLogItemVO> items,
        long total,
        int page,
        int size,
        @JsonProperty("has_more") boolean hasMore
) {
}

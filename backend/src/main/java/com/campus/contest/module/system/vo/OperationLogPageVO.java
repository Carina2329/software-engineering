package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * EP-010 操作日志分页响应。
 *
 * @param items 当前页日志摘要，不包含完整 params
 * @param total 满足筛选条件的总记录数
 * @param page 当前页码
 * @param size 当前页大小
 * @param hasMore 是否存在下一页
 */
public record OperationLogPageVO(
        List<OperationLogItemVO> items,
        long total,
        int page,
        int size,
        @JsonProperty("has_more") boolean hasMore
) {
}

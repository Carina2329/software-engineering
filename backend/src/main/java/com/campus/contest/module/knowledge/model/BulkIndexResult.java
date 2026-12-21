package com.campus.contest.module.knowledge.model;

import java.util.List;

/**
 * ES 批量写入的结果汇总。
 *
 * @param success   是否所有 item 均写入成功
 * @param itemCount 本次提交的 item 总数
 * @param failedIds 写入失败 item 对应的 chunkId 列表
 */
public record BulkIndexResult(
        boolean success,
        int itemCount,
        List<String> failedIds
) {
}

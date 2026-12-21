package com.campus.contest.searchsync.service;

import java.util.List;

/**
 * 全量重建最终输出，也会由 SearchSyncApplication 以 JSON 打印到标准输出，
 * 作为验收日志和交接证据。
 *
 * @param physicalIndex            新物理索引
 * @param alias                    对外查询 alias
 * @param mysqlDocumentCount       最终 MySQL 文档数
 * @param elasticsearchDocumentCount 最终 ES 文档数
 * @param batchCount               bulk 批次数
 * @param previousIndices          alias 切换前的旧索引
 */
public record BootstrapResult(
        String physicalIndex,
        String alias,
        long mysqlDocumentCount,
        long elasticsearchDocumentCount,
        int batchCount,
        List<String> previousIndices
) {
}

package com.campus.contest.searchsync.service;

import java.util.List;

/**
 * 暂存索引导入完成后的中间结果。
 * 此对象产生后 alias 尚未切换，业务仍查询旧索引；可以继续补消费增量或执行失败清理。
 *
 * @param physicalIndex        本次新建的版本化物理索引名
 * @param alias                准备切换的目标别名，例如 contest_search_live
 * @param sourceCountBefore    全量开始前 MySQL 有效文档数
 * @param sourceCountAfterLoad 全量读完后的 MySQL 有效文档数，用于检测全量期间是否变化
 * @param elasticsearchCount   当前暂存索引里已写入的 ES 文档数
 * @param batchCount           bulk 写入批次数，用于结果输出和排查性能
 * @param previousIndices      alias 切换前指向的旧物理索引列表
 */
public record StagedBootstrap(
        String physicalIndex,
        String alias,
        long sourceCountBefore,
        long sourceCountAfterLoad,
        long elasticsearchCount,
        int batchCount,
        List<String> previousIndices
) {
}

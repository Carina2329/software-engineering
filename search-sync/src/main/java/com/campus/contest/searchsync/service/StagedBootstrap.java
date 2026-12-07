package com.campus.contest.searchsync.service;

import java.util.List;

/**
 * 暂存索引导入完成后的中间结果。
 * 此对象产生后 alias 尚未切换，可以继续补消费或执行失败清理。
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

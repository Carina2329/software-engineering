package com.campus.contest.searchsync.service;

import java.util.List;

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

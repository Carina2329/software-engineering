package com.campus.contest.searchsync.service;

import java.util.List;

public record BootstrapResult(
        String physicalIndex,
        String alias,
        long mysqlDocumentCount,
        long elasticsearchDocumentCount,
        int batchCount,
        List<String> previousIndices
) {
}

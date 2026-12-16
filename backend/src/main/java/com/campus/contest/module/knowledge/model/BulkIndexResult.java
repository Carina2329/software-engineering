package com.campus.contest.module.knowledge.model;

import java.util.List;

public record BulkIndexResult(
        boolean success,
        int itemCount,
        List<String> failedIds
) {
}

package com.campus.contest.module.knowledge.model;

import java.util.Set;

public record IndexVerifyResult(
        Set<String> missingIds,
        Set<String> extraIds
) {

    public boolean consistent() {
        return missingIds.isEmpty() && extraIds.isEmpty();
    }
}

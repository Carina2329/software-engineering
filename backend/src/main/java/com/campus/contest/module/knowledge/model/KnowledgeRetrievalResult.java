package com.campus.contest.module.knowledge.model;

import java.util.List;

public record KnowledgeRetrievalResult(
        List<RetrievedChunk> chunks,
        boolean sufficient,
        double keywordCoverage,
        String failureReason
) {

    public static KnowledgeRetrievalResult empty(String reason) {
        return new KnowledgeRetrievalResult(List.of(), false, 0d, reason);
    }
}

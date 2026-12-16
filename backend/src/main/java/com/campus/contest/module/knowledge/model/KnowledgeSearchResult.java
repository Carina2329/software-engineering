package com.campus.contest.module.knowledge.model;

import java.util.List;

public record KnowledgeSearchResult(
        List<KnowledgeSearchHit> bm25Hits,
        List<KnowledgeSearchHit> vectorHits
) {

    public static KnowledgeSearchResult empty() {
        return new KnowledgeSearchResult(List.of(), List.of());
    }
}

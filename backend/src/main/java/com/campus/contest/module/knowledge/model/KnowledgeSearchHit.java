package com.campus.contest.module.knowledge.model;

public record KnowledgeSearchHit(
        String chunkId,
        Long docId,
        int docVersion,
        int chunkNo,
        String title,
        String sectionPath,
        Integer pageNo,
        String content,
        double score,
        String effectiveFrom
) {
}

package com.campus.contest.module.knowledge.model;

public record KnowledgeChunkDraft(
        int chunkNo,
        String sectionPath,
        Integer pageNo,
        String content,
        int tokenCount
) {
}

package com.campus.contest.module.knowledge.model;

import com.campus.contest.module.contest.mapper.ContestAccessCriteria;

import java.util.List;

public record KnowledgeSearchQuery(
        String query,
        List<Float> queryVector,
        ContestAccessCriteria criteria,
        Long editionId,
        Long contestId,
        int topK
) {
}

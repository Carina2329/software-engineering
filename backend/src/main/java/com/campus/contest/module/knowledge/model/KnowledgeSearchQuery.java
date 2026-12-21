package com.campus.contest.module.knowledge.model;

import com.campus.contest.module.contest.mapper.ContestAccessCriteria;

import java.util.List;

/**
 * 知识库检索查询条件。
 *
 * @param query       查询文本，用于 BM25 multi_match
 * @param queryVector 查询向量，为空时跳过 kNN 检索
 * @param criteria    当前用户的竞赛访问条件，用于构造范围可见性过滤
 * @param editionId   当前届次上下文，可为 null
 * @param contestId   当前届次所属竞赛 ID，用于命中只带 contest_id 的 CONTEST 文档
 * @param topK        每路检索返回的候选数量
 */
public record KnowledgeSearchQuery(
        String query,
        List<Float> queryVector,
        ContestAccessCriteria criteria,
        Long editionId,
        Long contestId,
        int topK
) {
}

package com.campus.contest.module.knowledge.model;

import java.util.List;

/**
 * 索引网关返回的两路原始召回结果，尚未融合。
 *
 * @param bm25Hits   BM25 文本检索命中
 * @param vectorHits kNN 向量检索命中，未提供查询向量时为空列表
 */
public record KnowledgeSearchResult(
        List<KnowledgeSearchHit> bm25Hits,
        List<KnowledgeSearchHit> vectorHits
) {

    /**
     * 构造空结果，两路命中均为空列表。
     */
    public static KnowledgeSearchResult empty() {
        return new KnowledgeSearchResult(List.of(), List.of());
    }
}

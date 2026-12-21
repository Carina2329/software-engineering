package com.campus.contest.module.knowledge.model;

import java.util.List;

/**
 * 知识库检索结果，供上层（如 AI 问答）判断是否具备回答依据。
 *
 * @param chunks          命中的片段列表，带 c1、c2… 引用编号
 * @param sufficient      证据是否充分，false 时上层应拒答
 * @param keywordCoverage 查询关键词在命中片段中的覆盖率
 * @param failureReason   无充分证据或失败时的原因说明，正常时为 null
 */
public record KnowledgeRetrievalResult(
        List<RetrievedChunk> chunks,
        boolean sufficient,
        double keywordCoverage,
        String failureReason
) {

    /**
     * 构造空结果：无片段、证据不充分、覆盖率为 0，并记录原因。
     */
    public static KnowledgeRetrievalResult empty(String reason) {
        return new KnowledgeRetrievalResult(List.of(), false, 0d, reason);
    }
}

package com.campus.contest.module.knowledge.model;

/**
 * 通过校验并带引用编号的检索片段。chunkKey 是 ES _id，citation 回查使用它。
 */
public record RetrievedChunk(
        String citationId,
        String chunkKey,
        String title,
        int docVersion,
        String sectionPath,
        Integer pageNo,
        String content,
        double score,
        String effectiveFrom
) {
}

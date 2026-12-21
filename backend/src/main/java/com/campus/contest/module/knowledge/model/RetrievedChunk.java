package com.campus.contest.module.knowledge.model;

/**
 * 通过校验并带引用编号的检索片段。chunkKey 是 ES _id，citation 回查使用它。
 *
 * @param citationId    引用编号，按融合顺序生成，形如 c1、c2
 * @param chunkKey      ES 文档 {@code _id}，引用回查使用
 * @param title         文档标题
 * @param docVersion    文档版本号
 * @param sectionPath   切片章节路径
 * @param pageNo        页码
 * @param content       切片正文
 * @param score         RRF 融合分数
 * @param effectiveFrom 生效开始时间字符串，可为 null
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

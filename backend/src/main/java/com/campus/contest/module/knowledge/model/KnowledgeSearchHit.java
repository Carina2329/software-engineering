package com.campus.contest.module.knowledge.model;

/**
 * 单条 ES 检索命中，BM25 与向量检索两路共用该结构。
 *
 * @param chunkId       ES 文档 {@code _id}，即切片 chunkKey
 * @param docId         所属文档 ID，由字符串解析得到，解析失败为 null
 * @param docVersion    文档版本号
 * @param chunkNo       切片序号
 * @param title         文档标题
 * @param sectionPath   切片章节路径
 * @param pageNo        页码
 * @param content       切片正文
 * @param score         命中的相关度评分；融合阶段会被替换为 RRF 分数
 * @param effectiveFrom 生效开始时间字符串，可为 null
 */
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

package com.campus.contest.module.knowledge.model;

/**
 * 切片器产出的单个切片草稿，尚未持久化。
 *
 * @param chunkNo     切片在文档内的序号，从 1 开始
 * @param sectionPath 切片所属章节路径，无标题时为 null
 * @param pageNo      页码，MD/TXT 切片固定为 null
 * @param content     切片正文
 * @param tokenCount  按字符数估算的 token 数
 */
public record KnowledgeChunkDraft(
        int chunkNo,
        String sectionPath,
        Integer pageNo,
        String content,
        int tokenCount
) {
}

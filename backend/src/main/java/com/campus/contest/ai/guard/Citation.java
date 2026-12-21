package com.campus.contest.ai.guard;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 回答正文中可追溯的引用出处，对应知识库片段或文档元信息。
 *
 * <p>对外 JSON 字段使用 snake_case，由 {@code @JsonProperty} 显式映射，
 * 与前端展示的引用列表字段保持一致。</p>
 *
 * @param index         正文中引用序号（从 1 开始）
 * @param chunkId       知识库切块 ID
 * @param docTitle      来源文档标题
 * @param docVersion    来源文档版本号
 * @param sectionPath   文档章节路径
 * @param pageNo        来源页码；非分页文档或未知时为 null
 * @param snippet       命中的原文片段摘要
 * @param effectiveFrom 文档或规则生效起始时间（原始字符串）
 */
public record Citation(
        int index,
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("doc_title") String docTitle,
        @JsonProperty("doc_version") int docVersion,
        @JsonProperty("section_path") String sectionPath,
        @JsonProperty("page_no") Integer pageNo,
        String snippet,
        @JsonProperty("effective_from") String effectiveFrom
) {
}

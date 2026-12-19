package com.campus.contest.module.knowledge.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 写入 AI 独立索引 contest_kb_chunks_v1 的 chunk 文档。
 *
 * <p>status/visibility/school_id/province_code/owner_org_id/edition_id 与现网检索
 * 文档保持同名字段，目的是让 {@code SearchSecurityQueryBuilder} 原样复用。</p>
 */
public record KnowledgeIndexDocument(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("doc_id") String docId,
        @JsonProperty("doc_version") int docVersion,
        @JsonProperty("chunk_no") int chunkNo,
        @JsonProperty("title") String title,
        @JsonProperty("section_path") String sectionPath,
        @JsonProperty("page_no") Integer pageNo,
        @JsonProperty("content") String content,
        @JsonProperty("content_vector") List<Float> contentVector,
        @JsonProperty("scope_type") String scopeType,
        @JsonProperty("province_code") String provinceCode,
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("school_id") String schoolId,
        @JsonProperty("owner_org_id") String ownerOrgId,
        @JsonProperty("status") String status,
        @JsonProperty("visibility") String visibility,
        @JsonProperty("effective_from") String effectiveFrom,
        @JsonProperty("effective_to") String effectiveTo
) {
}

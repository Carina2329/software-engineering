package com.campus.contest.module.knowledge.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 写入 AI 独立索引 contest_kb_chunks_v1 的 chunk 文档。
 *
 * <p>status/visibility/school_id/province_code/owner_org_id/edition_id 与现网检索
 * 文档保持同名字段，目的是让 {@code SearchSecurityQueryBuilder} 原样复用。</p>
 *
 * @param chunkId       ES 文档 {@code _id}，取值为切片的 chunkKey
 * @param docId         所属文档 ID 字符串
 * @param docVersion    文档版本号
 * @param chunkNo       切片序号
 * @param title         文档标题
 * @param sectionPath   切片章节路径
 * @param pageNo        页码，MD/TXT 切片为 null
 * @param content       切片正文，参与 BM25 文本检索
 * @param contentVector 切片正文向量，参与 kNN 向量检索
 * @param scopeType     范围类型，用于可见性过滤
 * @param provinceCode  省份编码安全字段
 * @param contestId     竞赛 ID 字符串安全字段
 * @param editionId     届次 ID 字符串安全字段
 * @param schoolId      学校 ID 字符串安全字段
 * @param ownerOrgId    主办组织 ID 字符串安全字段
 * @param status        文档状态，检索只保留 PUBLISHED
 * @param visibility    可见性标记
 * @param effectiveFrom 生效开始时间 ISO 字符串，可为 null
 * @param effectiveTo   生效结束时间 ISO 字符串，可为 null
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

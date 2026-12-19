package com.campus.contest.module.knowledge.service;

import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;

import java.util.Collection;
import java.util.List;

/**
 * AI 知识库索引网关。
 *
 * <p>写入使用按文档隔离的版本化 staging 索引，发布时原子切换别名
 * {@code kb_chunk_live} 后删除旧索引；检索只走别名，未发布内容不可见。</p>
 */
public interface KnowledgeIndexGateway {

    /**
     * 为指定文档创建（或重建）staging 索引，返回索引名。
     */
    String createStagingIndex(String docKey);

    /**
     * 按文档键推导 staging 索引名，供显式发布时定位。
     */
    String stagingIndexName(String docKey);

    /**
     * 把当前别名索引中除指定文档外的已发布 chunk 复制到 staging，保证切换后其他文档仍可检索。
     */
    void copyFromAlias(String stagingIndex, String excludeDocId);

    BulkIndexResult bulkIndex(String index, List<KnowledgeIndexDocument> documents);

    IndexVerifyResult verifyIds(String index, Collection<String> expectedIds);

    /**
     * 删除旧版本文档的全部 chunk（按 doc_id 精确删除），避免新旧规则同时被检索。
     */
    void deleteByDocIds(String index, Collection<String> docIds);

    /**
     * 清理失败入库写入的 chunk，幂等操作。
     */
    void deleteByChunkIds(String index, Collection<String> chunkIds);

    /**
     * 发布前把 staging 中文档状态改为 PUBLISHED，检索只返回 PUBLISHED 文档。
     */
    void markPublished(String index, Collection<String> docIds);

    /**
     * 删除旧 chunk 前先归档，使旧版本立即不可检索，删除失败也不会与新版本混用。
     */
    void markArchived(String index, Collection<String> docIds);

    /**
     * 原子切换别名到新索引，并移除旧索引上的同名别名。
     */
    void switchAliasTo(String index);

    /**
     * 当前别名指向的物理索引；没有别名时返回 null。
     */
    String currentAliasIndex();

    /**
     * 删除旧版本物理索引；索引不存在时忽略。
     */
    void deleteIndex(String index);

    KnowledgeSearchResult search(KnowledgeSearchQuery query);

    boolean available();
}

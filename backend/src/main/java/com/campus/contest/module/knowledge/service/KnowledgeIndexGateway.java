package com.campus.contest.module.knowledge.service;

import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;

import java.util.Collection;
import java.util.List;

/**
 * AI 知识库索引网关。索引与现网检索隔离，读取使用别名 kb_chunk_live。
 */
public interface KnowledgeIndexGateway {

    void ensureIndex();

    BulkIndexResult bulkIndex(List<KnowledgeIndexDocument> documents);

    IndexVerifyResult verifyIds(Collection<String> expectedIds);

    /**
     * 删除旧版本文档的全部 chunk（按 doc_id 精确删除），避免新旧规则同时被检索。
     */
    void deleteByDocIds(Collection<String> docIds);

    /**
     * 清理失败入库写入的 chunk，幂等操作。
     */
    void deleteByChunkIds(Collection<String> chunkIds);

    void switchAlias();

    KnowledgeSearchResult search(KnowledgeSearchQuery query);

    boolean available();
}

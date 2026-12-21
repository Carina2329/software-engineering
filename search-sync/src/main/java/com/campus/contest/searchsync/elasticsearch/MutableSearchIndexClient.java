package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.model.ContestSearchDocument;

/**
 * 增量同步需要的可写索引能力。
 * 文档主键始终是 edition_id，write/delete 都按该 ID 幂等执行。
 */
public interface MutableSearchIndexClient extends SearchIndexClient {

    /** 写入或覆盖一篇届次文档；_id 固定 edition_id，重复写入同一文档是幂等的。 */
    void upsertDocument(String index, ContestSearchDocument document);

    /** 按 edition_id 删除文档；ES 返回 404 表示本来就不存在，也按删除成功处理，方便重放。 */
    void deleteDocument(String index, String editionId);
}

package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.model.ContestSearchDocument;

/**
 * 单个 ES 文档变更动作。
 * document=null 表示删除，否则表示按 editionId upsert。
 *
 * @param editionId 目标 ES 文档 ID，固定为 edition_id
 * @param document  要写入的完整文档；为 null 时表示删除
 */
public record DocumentChange(String editionId, ContestSearchDocument document) {

    /** 构造一次 upsert 动作；文档 ID 直接取文档内的 editionId，保证两者永远一致。 */
    public static DocumentChange upsert(ContestSearchDocument document) {
        return new DocumentChange(document.editionId(), document);
    }

    /** 构造一次删除动作；只保留 editionId，不需要构造完整文档。 */
    public static DocumentChange delete(String editionId) {
        return new DocumentChange(editionId, null);
    }

    /** 判断当前动作是否删除；CanalIncrementalSyncService 据此选择 delete 或 upsert。 */
    public boolean isDelete() {
        return document == null;
    }
}

package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.model.ContestSearchDocument;

/**
 * 单个 ES 文档变更动作。
 * document=null 表示删除，否则表示按 editionId upsert。
 */
public record DocumentChange(String editionId, ContestSearchDocument document) {

    public static DocumentChange upsert(ContestSearchDocument document) {
        return new DocumentChange(document.editionId(), document);
    }

    public static DocumentChange delete(String editionId) {
        return new DocumentChange(editionId, null);
    }

    public boolean isDelete() {
        return document == null;
    }
}

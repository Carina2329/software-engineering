package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.model.ContestSearchDocument;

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

package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.model.ContestSearchDocument;

public interface MutableSearchIndexClient extends SearchIndexClient {

    void upsertDocument(String index, ContestSearchDocument document);

    void deleteDocument(String index, String editionId);
}

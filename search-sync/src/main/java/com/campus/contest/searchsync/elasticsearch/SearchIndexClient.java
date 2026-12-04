package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.model.ContestSearchDocument;

import java.util.List;

public interface SearchIndexClient {

    boolean ping();

    boolean indexExists(String index);

    List<String> resolveAlias(String alias);

    void createIndex(String index, String definitionJson);

    void addAlias(String index, String alias);

    void bulkIndex(String index, List<ContestSearchDocument> documents);

    void refresh(String index);

    long count(String index);

    void switchAlias(String alias, String newIndex, List<String> oldIndices);

    void deleteIndex(String index);
}

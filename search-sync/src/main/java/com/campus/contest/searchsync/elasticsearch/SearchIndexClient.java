package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.model.ContestSearchDocument;

import java.util.List;

/**
 * 全量索引生命周期接口。
 *
 * <p>抽象出接口后，SearchIndexBootstrapService 的测试可以验证
 * “数量一致后才切 alias”等顺序，而不必每个测试都启动真实 ES。</p>
 */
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

package com.campus.contest.module.knowledge.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchHit;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;
import com.campus.contest.module.search.service.SearchSecurityQueryBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 基于 Elasticsearch 的知识库索引网关。
 *
 * <p>索引写入使用幂等 _id，校验同时检查 _bulk 每个 item 的 errors 与 _id 集合差集；
 * 检索请求的安全过滤直接复用 {@link SearchSecurityQueryBuilder}，保证与竞赛搜索
 * 使用同一套可见性规则。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ElasticsearchKnowledgeIndexGateway implements KnowledgeIndexGateway {

    private final ElasticsearchClient elasticsearchClient;
    private final SearchSecurityQueryBuilder securityQueryBuilder;
    private final AiProperties properties;

    @Override
    public void ensureIndex() {
        try {
            boolean exists = elasticsearchClient.indices()
                    .exists(request -> request.index(properties.getKnowledgeIndex()))
                    .value();
            if (exists) {
                return;
            }
            try (var input = new ClassPathResource("ai/kb-index-mapping.json").getInputStream();
                 Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                elasticsearchClient.indices().create(request -> request
                        .index(properties.getKnowledgeIndex())
                        .withJson(reader));
            }
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public BulkIndexResult bulkIndex(List<KnowledgeIndexDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return new BulkIndexResult(true, 0, List.of());
        }
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder();
            for (KnowledgeIndexDocument document : documents) {
                builder.operations(operation -> operation.index(index -> index
                        .index(properties.getKnowledgeIndex())
                        .id(document.chunkId())
                        .document(document)));
            }
            // 入库后立即做 _id 差集校验，必须强制刷新，避免 ES 近实时刷新窗口误判缺失。
            builder.refresh(Refresh.True);
            BulkResponse response = elasticsearchClient.bulk(builder.build());
            List<String> failedIds = new ArrayList<>();
            for (BulkResponseItem item : response.items()) {
                if (item.error() != null) {
                    failedIds.add(item.id());
                }
            }
            return new BulkIndexResult(failedIds.isEmpty(), response.items().size(), failedIds);
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public IndexVerifyResult verifyIds(Collection<String> expectedIds) {
        Set<String> expected = new LinkedHashSet<>(expectedIds);
        if (expected.isEmpty()) {
            return new IndexVerifyResult(Set.of(), Set.of());
        }
        try {
            SearchResponse<Void> response = elasticsearchClient.search(
                    request -> request
                            .index(properties.getKnowledgeIndex())
                            .size(Math.max(10, expected.size() + 20))
                            .query(query -> query.ids(ids -> ids.values(new ArrayList<>(expected))))
                            .source(source -> source.fetch(false)),
                    Void.class
            );
            Set<String> found = new HashSet<>();
            for (Hit<Void> hit : response.hits().hits()) {
                found.add(hit.id());
            }
            Set<String> missing = new LinkedHashSet<>(expected);
            missing.removeAll(found);
            Set<String> extra = new LinkedHashSet<>(found);
            extra.removeAll(expected);
            return new IndexVerifyResult(missing, extra);
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void deleteByDocIds(Collection<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return;
        }
        try {
            var response = elasticsearchClient.deleteByQuery(request -> request
                    .index(properties.getKnowledgeIndex())
                    .refresh(true)
                    .query(query -> query.terms(term -> term
                            .field("doc_id")
                            .terms(terms -> terms.value(
                                    docIds.stream().map(FieldValue::of).toList())))));
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 旧版本 chunk 删除失败");
            }
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void deleteByChunkIds(Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder();
            for (String chunkId : chunkIds) {
                builder.operations(operation -> operation.delete(delete -> delete
                        .index(properties.getKnowledgeIndex())
                        .id(chunkId)));
            }
            builder.refresh(Refresh.True);
            elasticsearchClient.bulk(builder.build());
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void switchAlias() {
        try {
            var remove = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    action.remove(rem -> rem.index("*").alias(properties.getKnowledgeAlias())));
            var add = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    action.add(added -> added.index(properties.getKnowledgeIndex())
                            .alias(properties.getKnowledgeAlias())));
            elasticsearchClient.indices().updateAliases(request -> request.actions(remove, add));
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public KnowledgeSearchResult search(KnowledgeSearchQuery query) {
        if (query.query() == null || query.query().isBlank()) {
            return KnowledgeSearchResult.empty();
        }
        try {
            List<Query> filters = buildFilters(query);
            Query textQuery = Query.of(q -> q.bool(bool -> bool
                    .filter(filters)
                    .must(must -> must.multiMatch(multi -> multi
                            .query(query.query())
                            .fields("title^3", "section_path^2", "content")
                            .type(co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType.BestFields)))));
            SearchResponse<KnowledgeIndexDocument> bm25Response = elasticsearchClient.search(
                    request -> request
                            .index(properties.getKnowledgeAlias())
                            .size(query.topK())
                            .query(textQuery),
                    KnowledgeIndexDocument.class
            );
            List<KnowledgeSearchHit> bm25Hits = toHits(bm25Response);

            List<KnowledgeSearchHit> vectorHits = List.of();
            if (query.queryVector() != null && !query.queryVector().isEmpty()) {
                SearchResponse<KnowledgeIndexDocument> vectorResponse = elasticsearchClient.search(
                        request -> request
                                .index(properties.getKnowledgeAlias())
                                .size(query.topK())
                                .query(q -> q.bool(bool -> bool.filter(filters)))
                                .knn(knn -> knn
                                        .field("content_vector")
                                        .queryVector(query.queryVector())
                                        .k((long) query.topK())
                                        .numCandidates(Math.max(query.topK() * 4L, 20L))
                                        .filter(filters)),
                        KnowledgeIndexDocument.class
                );
                vectorHits = toHits(vectorResponse);
            }
            return new KnowledgeSearchResult(bm25Hits, vectorHits);
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public boolean available() {
        try {
            return elasticsearchClient.indices()
                    .exists(request -> request.index(properties.getKnowledgeAlias()))
                    .value();
        } catch (Exception exception) {
            return false;
        }
    }

    List<Query> buildFilters(KnowledgeSearchQuery query) {
        List<Query> filters = new ArrayList<>();
        filters.add(knowledgeSecurityQuery(query));
        if (query.editionId() != null) {
            List<Query> editionClauses = List.of(
                    Query.of(q -> q.term(term -> term
                            .field("edition_id")
                            .value(FieldValue.of(String.valueOf(query.editionId()))))),
                    terms("scope_type", List.of("GLOBAL", "PROVINCE"))
            );
            filters.add(anyOf(editionClauses));
        } else {
            filters.add(terms("scope_type", List.of("GLOBAL", "PROVINCE")));
        }
        return filters;
    }

    /**
     * 知识库检索安全过滤。
     *
     * <p>非全局管理员复用 {@link SearchSecurityQueryBuilder} 时只匹配其组织/省份/赛事范围，
     * 不会包含 {@code owner_org_id=null} 的 GLOBAL/PUBLIC 知识文档；这里显式补一个
     * 「GLOBAL 且 PUBLIC」分支，避免省级/校级/赛事管理员检索不到全局规则。</p>
     */
    private Query knowledgeSecurityQuery(KnowledgeSearchQuery query) {
        Query base = securityQueryBuilder.build(query.criteria());
        if (query.criteria() != null && query.criteria().isManager() && !query.criteria().isGlobal()) {
            Query globalPublic = Query.of(q -> q.bool(bool -> bool
                    .filter(terms("scope_type", List.of("GLOBAL")))
                    .filter(Query.of(term -> term.term(value -> value
                            .field("visibility")
                            .value(FieldValue.of("PUBLIC")))))));
            return anyOf(List.of(base, globalPublic));
        }
        return base;
    }

    private Query anyOf(List<Query> clauses) {
        return Query.of(q -> q.bool(bool -> bool
                .should(clauses)
                .minimumShouldMatch("1")));
    }

    private Query terms(String field, List<String> values) {
        return Query.of(q -> q.terms(term -> term
                .field(field)
                .terms(termValues -> termValues.value(
                        values.stream().map(FieldValue::of).toList()))));
    }

    private List<KnowledgeSearchHit> toHits(SearchResponse<KnowledgeIndexDocument> response) {
        List<KnowledgeSearchHit> hits = new ArrayList<>();
        if (response.hits() == null || response.hits().hits() == null) {
            return hits;
        }
        for (Hit<KnowledgeIndexDocument> hit : response.hits().hits()) {
            KnowledgeIndexDocument document = hit.source();
            if (document == null) {
                continue;
            }
            hits.add(new KnowledgeSearchHit(
                    hit.id(),
                    parseLong(document.docId()),
                    document.docVersion(),
                    document.chunkNo(),
                    document.title(),
                    document.sectionPath(),
                    document.pageNo(),
                    document.content(),
                    hit.score() == null ? 0d : hit.score(),
                    document.effectiveFrom()
            ));
        }
        return hits;
    }

    private static Long parseLong(String value) {
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static BizException unavailable(Throwable cause) {
        log.warn("AI knowledge ES operation failed: {}", cause.getClass().getSimpleName());
        return new BizException(
                ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                "知识库检索服务暂不可用"
        );
    }
}

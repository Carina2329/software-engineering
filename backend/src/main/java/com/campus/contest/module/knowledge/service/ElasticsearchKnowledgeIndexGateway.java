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
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchHit;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;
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
 * 检索使用知识库独立的五种 scope 过滤（GLOBAL/PROVINCE/CONTEST/EDITION/SCHOOL），
 * 不复用竞赛搜索的文档可见性字段，避免两套语义互相污染。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ElasticsearchKnowledgeIndexGateway implements KnowledgeIndexGateway {

    private final ElasticsearchClient elasticsearchClient;
    private final AiProperties properties;

    @Override
    public String createStagingIndex(String docKey) {
        String index = stagingIndexName(docKey);
        try {
            boolean exists = elasticsearchClient.indices()
                    .exists(request -> request.index(index))
                    .value();
            if (exists) {
                elasticsearchClient.indices().delete(request -> request.index(index));
            }
            try (var input = new ClassPathResource("ai/kb-index-mapping.json").getInputStream();
                 Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                elasticsearchClient.indices().create(request -> request
                        .index(index)
                        .withJson(reader));
            }
            return index;
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public String stagingIndexName(String docKey) {
        String safe = docKey == null ? "unknown" : docKey.replaceAll("[^a-zA-Z0-9_-]", "_");
        return properties.getKnowledgeIndex() + "_staging_" + safe;
    }

    @Override
    public void copyFromAlias(String stagingIndex, String excludeDocId) {
        String currentIndex = currentAliasIndex();
        if (currentIndex == null) {
            return;
        }
        try {
            var response = elasticsearchClient.reindex(request -> request
                    .source(source -> source
                            .index(properties.getKnowledgeAlias())
                            .query(query -> query.bool(bool -> bool
                                    .mustNot(mustNot -> mustNot.term(term -> term
                                            .field("doc_id")
                                            .value(FieldValue.of(excludeDocId)))))))
                    .dest(dest -> dest.index(stagingIndex))
                    .refresh(true));
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 既有文档复制失败");
            }
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public BulkIndexResult bulkIndex(String index, List<KnowledgeIndexDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return new BulkIndexResult(true, 0, List.of());
        }
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder();
            for (KnowledgeIndexDocument document : documents) {
                builder.operations(operation -> operation.index(indexBuilder -> indexBuilder
                        .index(index)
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
    public IndexVerifyResult verifyIds(String index, Collection<String> expectedIds) {
        Set<String> expected = new LinkedHashSet<>(expectedIds);
        if (expected.isEmpty()) {
            return new IndexVerifyResult(Set.of(), Set.of());
        }
        try {
            SearchResponse<Void> response = elasticsearchClient.search(
                    request -> request
                            .index(index)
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
    public void deleteByDocIds(String index, Collection<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return;
        }
        try {
            var response = elasticsearchClient.deleteByQuery(request -> request
                    .index(index)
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
    public void deleteByChunkIds(String index, Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder();
            for (String chunkId : chunkIds) {
                builder.operations(operation -> operation.delete(delete -> delete
                        .index(index)
                        .id(chunkId)));
            }
            builder.refresh(Refresh.True);
            elasticsearchClient.bulk(builder.build());
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void switchAliasTo(String index) {
        try {
            var remove = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    action.remove(rem -> rem.index("*").alias(properties.getKnowledgeAlias())));
            var add = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    action.add(added -> added.index(index)
                            .alias(properties.getKnowledgeAlias())));
            elasticsearchClient.indices().updateAliases(request -> request.actions(remove, add));
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public String currentAliasIndex() {
        try {
            var response = elasticsearchClient.indices()
                    .getAlias(request -> request.name(properties.getKnowledgeAlias()));
            return response.result().keySet().stream().findFirst().orElse(null);
        } catch (Exception exception) {
            return null;
        }
    }

    @Override
    public void deleteIndex(String index) {
        if (index == null || index.isBlank()) {
            return;
        }
        try {
            elasticsearchClient.indices().delete(request -> request
                    .index(index)
                    .ignoreUnavailable(true));
        } catch (IOException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void markPublished(String index, Collection<String> docIds) {
        updateStatus(index, docIds, "PUBLISHED");
    }

    @Override
    public void markArchived(String index, Collection<String> docIds) {
        updateStatus(index, docIds, "ARCHIVED");
    }

    private void updateStatus(String index, Collection<String> docIds, String status) {
        if (docIds == null || docIds.isEmpty()) {
            return;
        }
        try {
            var response = elasticsearchClient.updateByQuery(request -> request
                    .index(index)
                    .refresh(true)
                    .query(query -> query.terms(term -> term
                            .field("doc_id")
                            .terms(terms -> terms.value(
                                    docIds.stream().map(FieldValue::of).toList()))))
                    .script(script -> script.inline(inline -> inline
                            .source("ctx._source.status = '" + status + "'"))));
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 文档状态更新失败: " + status);
            }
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

    /**
     * 知识库最终过滤：范围可见性（OR）与届次上下文（AND）同时生效。
     *
     * <p>五种 scope 的规则：</p>
     * <ul>
     *   <li>GLOBAL：scope_type=GLOBAL 且 visibility=PUBLIC，所有登录用户可见；</li>
     *   <li>PROVINCE：scope_type=PROVINCE 且 province_code 命中本人省份（管理员为授权省份集合）；</li>
     *   <li>SCHOOL：scope_type=SCHOOL 且 school_id 命中本人学校；</li>
     *   <li>CONTEST：管理员按 owner_org_id 授权；普通用户在届次上下文内按 edition_id 命中；</li>
     *   <li>EDITION：管理员按 edition_id 授权；普通用户在届次上下文内按当前 edition_id 命中。</li>
     * </ul>
     *
     * <p>带届次上下文时再 AND 一个条件：只保留该届次文档或与届次无关的文档，
     * 避免其他届次的 EDITION/CONTEST 文档混入结果。</p>
     */
    List<Query> buildFilters(KnowledgeSearchQuery query) {
        List<Query> filters = new ArrayList<>();
        filters.add(scopeVisibilityQuery(query));
        // 只有已发布文档可被检索；入库中（READY/EMBEDDED/PUBLISHING）一律不可见。
        filters.add(term("status", "PUBLISHED"));
        String now = java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
        filters.add(effectiveFromQuery(now));
        filters.add(effectiveToQuery(now));
        if (query.editionId() != null) {
            filters.add(editionContextQuery(query.editionId()));
        }
        return filters;
    }

    /** 生效时间：未设置视为立即生效，设置后必须不晚于当前时间。 */
    private Query effectiveFromQuery(String now) {
        return Query.of(q -> q.bool(bool -> bool
                .should(inner -> inner.bool(missing -> missing
                        .mustNot(mustNot -> mustNot.exists(exists -> exists.field("effective_from")))))
                .should(inner -> inner.range(range -> range
                        .field("effective_from")
                        .lte(co.elastic.clients.json.JsonData.of(now))))
                .minimumShouldMatch("1")));
    }

    /** 失效时间：未设置视为长期有效，设置后必须不早于当前时间。 */
    private Query effectiveToQuery(String now) {
        return Query.of(q -> q.bool(bool -> bool
                .should(inner -> inner.bool(missing -> missing
                        .mustNot(mustNot -> mustNot.exists(exists -> exists.field("effective_to")))))
                .should(inner -> inner.range(range -> range
                        .field("effective_to")
                        .gte(co.elastic.clients.json.JsonData.of(now))))
                .minimumShouldMatch("1")));
    }

    private Query scopeVisibilityQuery(KnowledgeSearchQuery query) {
        ContestAccessCriteria criteria = query.criteria();
        if (criteria != null && criteria.isManager() && criteria.isGlobal()) {
            return Query.of(q -> q.matchAll(matchAll -> matchAll));
        }
        List<Query> clauses = new ArrayList<>();
        // GLOBAL 规则对所有登录用户开放，但必须是 PUBLIC。
        clauses.add(Query.of(q -> q.bool(bool -> bool
                .filter(term("scope_type", "GLOBAL"))
                .filter(term("visibility", "PUBLIC")))));
        if (criteria != null && criteria.isManager()) {
            if (!criteria.getOrganizationIds().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "CONTEST"))
                        .filter(terms("owner_org_id", stringValues(criteria.getOrganizationIds()))))));
            }
            if (!criteria.getProvinceCodes().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "PROVINCE"))
                        .filter(terms("province_code", stringValues(criteria.getProvinceCodes()))))));
            }
            if (!criteria.getEventIds().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "EDITION"))
                        .filter(terms("edition_id", stringValues(criteria.getEventIds()))))));
            }
            // 学校管理员同样需要按本校 school_id 命中 SCHOOL 文档。
            if (criteria.getViewerSchoolId() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "SCHOOL"))
                        .filter(term("school_id", String.valueOf(criteria.getViewerSchoolId()))))));
            }
            return anyOf(clauses);
        }
        if (criteria != null) {
            if (criteria.getViewerSchoolId() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "SCHOOL"))
                        .filter(term("school_id", String.valueOf(criteria.getViewerSchoolId()))))));
            }
            if (criteria.getViewerProvinceCode() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "PROVINCE"))
                        .filter(term("province_code", String.valueOf(criteria.getViewerProvinceCode()))))));
            }
        }
        if (query.editionId() != null) {
            // CONTEST 文档可能只带 contest_id、不带 edition_id，需按当前届次所属竞赛命中。
            List<Query> contestClauses = new ArrayList<>();
            contestClauses.add(term("edition_id", String.valueOf(query.editionId())));
            if (query.contestId() != null) {
                contestClauses.add(term("contest_id", String.valueOf(query.contestId())));
            }
            clauses.add(Query.of(q -> q.bool(bool -> bool
                    .filter(term("scope_type", "CONTEST"))
                    .filter(anyOf(contestClauses)))));
            clauses.add(Query.of(q -> q.bool(bool -> bool
                    .filter(term("scope_type", "EDITION"))
                    .filter(term("edition_id", String.valueOf(query.editionId()))))));
        }
        return anyOf(clauses);
    }

    /** 届次上下文：该届次文档，或与届次无关（edition_id 不存在）的文档。 */
    private Query editionContextQuery(Long editionId) {
        Query sameEdition = Query.of(q -> q.term(term -> term
                .field("edition_id")
                .value(FieldValue.of(String.valueOf(editionId)))));
        Query editionAgnostic = Query.of(q -> q.bool(bool -> bool
                .mustNot(mustNot -> mustNot.exists(exists -> exists.field("edition_id")))));
        return anyOf(List.of(sameEdition, editionAgnostic));
    }

    private List<String> stringValues(List<Long> values) {
        return values.stream().map(String::valueOf).toList();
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

    private Query term(String field, String value) {
        return Query.of(q -> q.term(term -> term
                .field(field)
                .value(FieldValue.of(value))));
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

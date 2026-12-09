package com.campus.contest.module.search.gateway;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregate;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.CompletionSuggestOption;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.Suggestion;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 contest_search_live 别名的检索实现。
 *
 * 所有请求都经由 SearchRequestFactory 构造：EP-118 的候选过滤与 EP-119 的正式检索
 * 使用同一个安全过滤器，避免两条链路各写一套权限判断。
 */
@Component
@RequiredArgsConstructor
public class ElasticsearchContestSearchGateway implements ContestSearchGateway {

    private final ElasticsearchClient elasticsearchClient;
    private final SearchRequestFactory searchRequestFactory;

    @Override
    /**
     * 执行 completion suggester 并把命中文档展开成候选。
     *
     * <p>一篇 ES 文档同时代表一个竞赛名称来源和一个届次名称来源，所以可能产生
     * 一个 CONTEST 候选和一个 EDITION 候选。这里只生成候选，不执行最终权限和
     * 去重；这些工作由业务层统一完成。</p>
     */
    public List<SuggestCandidate> suggest(String prefix, int candidateSize) {
        try {
            SearchResponse<Void> response = elasticsearchClient.search(
                    searchRequestFactory.buildSuggestRequest(prefix, candidateSize),
                    Void.class
            );
            List<Suggestion<Void>> suggestions = response.suggest() == null
                    ? null
                    : response.suggest().get(SearchRequestFactory.SUGGEST_NAME);
            if (suggestions == null || suggestions.isEmpty()) {
                return List.of();
            }
            List<String> orderedIds = new ArrayList<>();
            for (Suggestion<Void> suggestion : suggestions) {
                if (!suggestion.isCompletion()) {
                    continue;
                }
                for (CompletionSuggestOption<Void> option : suggestion.completion().options()) {
                    if (option.id() != null && !orderedIds.contains(option.id())) {
                        orderedIds.add(option.id());
                    }
                }
            }
            if (orderedIds.isEmpty()) {
                return List.of();
            }
            Map<String, SearchDocument> documents = loadDocuments(orderedIds);
            List<SuggestCandidate> candidates = new ArrayList<>();
            for (String id : orderedIds) {
                SearchDocument document = documents.get(id);
                if (document == null) {
                    continue;
                }
                if (notBlank(document.getContestId()) && notBlank(document.getContestName())) {
                    candidates.add(new SuggestCandidate(
                            "CONTEST",
                            document.getContestId(),
                            document.getContestName(),
                            null,
                            scoreOf(suggestions, id)
                    ));
                }
                if (notBlank(document.getEditionId()) && notBlank(document.getEditionName())) {
                    candidates.add(new SuggestCandidate(
                            "EDITION",
                            document.getEditionId(),
                            document.getEditionName(),
                            document.getContestName(),
                            scoreOf(suggestions, id)
                    ));
                }
            }
            return candidates;
        } catch (IOException | ElasticsearchException exception) {
            throw unavailable(exception);
        }
    }

    /** 批量加载 completion 候选文档，使用 id 到文档的 Map 恢复候选对应关系。 */
    private Map<String, SearchDocument> loadDocuments(List<String> ids) throws IOException {
        SearchResponse<SearchDocument> response = elasticsearchClient.search(
                searchRequestFactory.buildLoadDocumentsRequest(ids),
                SearchDocument.class
        );
        Map<String, SearchDocument> documents = new LinkedHashMap<>();
        for (Hit<SearchDocument> hit : response.hits().hits()) {
            if (hit.source() != null) {
                documents.put(hit.id(), hit.source());
            }
        }
        return documents;
    }

    /** completion option 本身带评分；查不到评分时返回 0。 */
    private double scoreOf(List<Suggestion<Void>> suggestions, String documentId) {
        for (Suggestion<Void> suggestion : suggestions) {
            if (!suggestion.isCompletion()) {
                continue;
            }
            for (CompletionSuggestOption<Void> option : suggestion.completion().options()) {
                if (documentId.equals(option.id()) && option.score() != null) {
                    return option.score();
                }
            }
        }
        return 0d;
    }

    @Override
    /**
     * completion 候选不足时，使用名称字段执行普通全文召回。
     * 该请求在 factory 中已经包含统一安全 filter。
     */
    public List<SuggestCandidate> fallbackSuggest(
            String keyword,
            int candidateSize,
            ContestAccessCriteria criteria
    ) {
        try {
            SearchResponse<SearchDocument> response = elasticsearchClient.search(
                    searchRequestFactory.buildFallbackSuggestRequest(keyword, candidateSize, criteria),
                    SearchDocument.class
            );
            List<SuggestCandidate> candidates = new ArrayList<>();
            for (Hit<SearchDocument> hit : response.hits().hits()) {
                SearchDocument document = hit.source();
                if (document == null) {
                    continue;
                }
                double score = hit.score() == null ? 0d : hit.score();
                if (notBlank(document.getContestId()) && notBlank(document.getContestName())) {
                    candidates.add(new SuggestCandidate(
                            "CONTEST",
                            document.getContestId(),
                            document.getContestName(),
                            null,
                            score
                    ));
                }
                if (notBlank(document.getEditionId()) && notBlank(document.getEditionName())) {
                    candidates.add(new SuggestCandidate(
                            "EDITION",
                            document.getEditionId(),
                            document.getEditionName(),
                            document.getContestName(),
                            score
                    ));
                }
            }
            return candidates;
        } catch (IOException | ElasticsearchException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    /** 按统一安全条件过滤竞赛候选。 */
    public List<String> filterVisibleContests(
            List<String> contestIds,
            ContestAccessCriteria criteria
    ) {
        return filterVisible(contestIds, "contest_id", criteria);
    }

    @Override
    /** 按统一安全条件过滤届次候选。 */
    public List<String> filterVisibleEditions(
            List<String> editionIds,
            ContestAccessCriteria criteria
    ) {
        return filterVisible(editionIds, "edition_id", criteria);
    }

    @Override
    /**
     * 执行正式搜索，把 ES Hit 转成搜索模块的 SearchHit。
     * 此方法保留原始评分和高亮片段，结果聚合由 ContestSearchService 完成。
     */
    public SearchPage search(SearchRequestView request, ContestAccessCriteria criteria) {
        try {
            SearchResponse<SearchDocument> response = elasticsearchClient.search(
                    searchRequestFactory.build(request, criteria),
                    SearchDocument.class
            );
            List<SearchHit> hits = new ArrayList<>();
            for (Hit<SearchDocument> hit : response.hits().hits()) {
                SearchDocument document = hit.source();
                if (document == null) {
                    continue;
                }
                hits.add(new SearchHit(
                        document.getEditionId(),
                        document.getContestId(),
                        document.getContestName(),
                        document.getEditionName(),
                        document.getCategory(),
                        document.getCategoryName(),
                        document.getOrganizer(),
                        document.getLevel(),
                        document.getStatus(),
                        hit.score() == null ? 0d : hit.score(),
                        hit.highlight() == null ? Map.of() : hit.highlight()
                ));
            }
            return new SearchPage(hits);
        } catch (IOException | ElasticsearchException exception) {
            throw unavailable(exception);
        }
    }

    /**
     * 执行候选 ID 的安全过滤。
     *
     * <p>请求使用 terms 聚合返回可见 ID，不使用普通 hits，是因为一个 contest_id
     * 可能对应多篇 edition 文档。聚合能稳定回答“这个业务键至少有一篇可见文档吗”。</p>
     */
    private List<String> filterVisible(
            List<String> ids,
            String field,
            ContestAccessCriteria criteria
    ) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        try {
            SearchResponse<Void> response = elasticsearchClient.search(
                    searchRequestFactory.buildVisibleIdsRequest(ids, field, criteria),
                    Void.class
            );
            Aggregate aggregate = response.aggregations() == null
                    ? null
                    : response.aggregations().get(SearchRequestFactory.VISIBLE_IDS_AGGREGATION);
            if (aggregate == null || !aggregate.isSterms()) {
                return List.of();
            }
            return aggregate.sterms().buckets().array().stream()
                    .map(bucket -> bucket.key().stringValue())
                    .toList();
        } catch (IOException | ElasticsearchException exception) {
            throw unavailable(exception);
        }
    }

    /** 避免用空白文本生成没有意义的联想项。 */
    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * ES 地址、状态码和堆栈不返回给前端，只转换成统一内部错误。
     * 原始异常通过 cause 保留，供服务端日志排查。
     */
    private BizException unavailable(Exception cause) {
        BizException exception = new BizException(
                ErrorCode.INTERNAL_ERROR.getCode(),
                ErrorCode.INTERNAL_ERROR.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }
}

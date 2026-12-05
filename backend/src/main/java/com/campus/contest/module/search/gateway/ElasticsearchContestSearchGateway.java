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
 * 所有请求都经由 SearchRequestFactory 构造：EP-109 的候选过滤与 EP-110 的正式检索
 * 使用同一个安全过滤器，避免两条链路各写一套权限判断。
 */
@Component
@RequiredArgsConstructor
public class ElasticsearchContestSearchGateway implements ContestSearchGateway {

    private final ElasticsearchClient elasticsearchClient;
    private final SearchRequestFactory searchRequestFactory;

    @Override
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
    public List<String> filterVisibleContests(
            List<String> contestIds,
            ContestAccessCriteria criteria
    ) {
        return filterVisible(contestIds, "contest_id", criteria);
    }

    @Override
    public List<String> filterVisibleEditions(
            List<String> editionIds,
            ContestAccessCriteria criteria
    ) {
        return filterVisible(editionIds, "edition_id", criteria);
    }

    @Override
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
                        List.of(),
                        hit.highlight() == null ? Map.of() : hit.highlight()
                ));
            }
            return new SearchPage(hits);
        } catch (IOException | ElasticsearchException exception) {
            throw unavailable(exception);
        }
    }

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

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private BizException unavailable(Exception cause) {
        BizException exception = new BizException(
                ErrorCode.INTERNAL_ERROR.getCode(),
                ErrorCode.INTERNAL_ERROR.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }
}

package com.campus.contest.module.search.gateway;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.search.config.SearchElasticsearchProperties;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchRequestView;
import com.campus.contest.module.search.service.SearchSecurityQueryBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 检索请求构造。EP-109 的候选过滤与 EP-110 的正式检索都由这里生成请求，
 * 因此可以在不连接 Elasticsearch 的情况下断言两条链路都挂上了同一个安全过滤器。
 */
@Component
@RequiredArgsConstructor
public class SearchRequestFactory {

    public static final String SUGGEST_NAME = "contest-suggest";
    public static final String SUGGEST_FIELD = "suggest";
    public static final String VISIBLE_IDS_AGGREGATION = "visible_ids";

    /**
     * 冻结的字段权重与顺序，契约要求不得随请求变化。
     */
    public static final List<String> SEARCH_FIELDS = List.of(
            "contest_name^6",
            "edition_name^4",
            "category_name^3",
            "organizer^2",
            "intro^1"
    );

    /**
     * 联想 fallback 只匹配名称类字段，避免把简介中的词召回为联想项。
     */
    public static final List<String> FALLBACK_SUGGEST_FIELDS = List.of(
            "contest_name^6",
            "edition_name^4",
            "category_name^3"
    );

    public static final char HIGHLIGHT_START = '\u0001';
    public static final char HIGHLIGHT_END = '\u0002';

    private final SearchSecurityQueryBuilder securityQueryBuilder;
    private final SearchElasticsearchProperties properties;

    /**
     * EP-109 候选生成：关闭文本级去重，保证不同竞赛下的同名届次都能进入后续安全过滤。
     */
    public SearchRequest buildSuggestRequest(String prefix, int candidateSize) {
        return SearchRequest.of(request -> request
                .index(properties.getAlias())
                .size(0)
                .timeout(queryTimeout())
                .suggest(suggest -> suggest.suggesters(SUGGEST_NAME, field -> field
                        .prefix(prefix)
                        .completion(completion -> completion
                                .field(SUGGEST_FIELD)
                                .size(candidateSize)
                                .skipDuplicates(false)))));
    }

    public SearchRequest buildLoadDocumentsRequest(List<String> ids) {
        return SearchRequest.of(request -> request
                .index(properties.getAlias())
                .size(ids.size())
                .timeout(queryTimeout())
                .source(source -> source.fetch(true))
                .query(query -> query.ids(idsQuery -> idsQuery.values(ids))));
    }

    /**
     * EP-109 二次权限过滤：与 EP-110 共用一个安全过滤器，
     * 用 terms 聚合按业务主键返回全部可见 ID，避免同竞赛多届次文档导致漏判。
     */
    public SearchRequest buildVisibleIdsRequest(
            List<String> ids,
            String field,
            ContestAccessCriteria criteria
    ) {
        Query security = securityQueryBuilder.build(criteria);
        List<FieldValue> values = ids.stream().map(FieldValue::of).toList();
        return SearchRequest.of(request -> request
                .index(properties.getAlias())
                .size(0)
                .timeout(queryTimeout())
                .query(query -> query.bool(bool -> bool
                        .filter(security)
                        .filter(filter -> filter.terms(term -> term
                                .field(field)
                                .terms(termValues -> termValues.value(values))))))
                .aggregations(VISIBLE_IDS_AGGREGATION, aggregation -> aggregation
                        .terms(terms -> terms
                                .field(field)
                                .size(ids.size()))));
    }

    /**
     * EP-109 的安全 fallback：completion 过滤后不足 limit 时，
     * 用同一安全过滤器做普通全文召回，字段只覆盖竞赛名、届次名、分类名。
     */
    public SearchRequest buildFallbackSuggestRequest(
            String keyword,
            int size,
            ContestAccessCriteria criteria
    ) {
        Query security = securityQueryBuilder.build(criteria);
        return SearchRequest.of(request -> request
                .index(properties.getAlias())
                .size(size)
                .timeout(queryTimeout())
                .source(source -> source.fetch(true))
                .query(query -> query.bool(bool -> bool
                        .must(must -> must.multiMatch(multi -> multi
                                .query(keyword)
                                .fields(FALLBACK_SUGGEST_FIELDS)
                                .operator(Operator.Or)))
                        .filter(security)))
                .sort(List.of(scoreSort(), editionSort())));
    }

    public SearchRequest build(SearchRequestView request, ContestAccessCriteria criteria) {
        Query security = securityQueryBuilder.build(criteria);
        List<Query> filters = new ArrayList<>();
        filters.add(security);
        if (request.level() != null) {
            filters.add(term("level", request.level()));
        }
        if (request.category() != null) {
            filters.add(term("category", request.category()));
        }
        List<FieldValue> searchAfter = toFieldValues(request.searchAfter());

        return SearchRequest.of(search -> {
            search.index(properties.getAlias())
                    .size(request.size() + 1)
                    .timeout(queryTimeout())
                    .source(source -> source.fetch(true))
                    .query(query -> query.bool(bool -> bool
                            .must(must -> must.multiMatch(multi -> multi
                                    .query(request.keyword())
                                    .fields(SEARCH_FIELDS)
                                    .operator(Operator.Or)))
                            .filter(filters)))
                    .sort(List.of(scoreSort(), editionSort()))
                    .highlight(highlight -> highlight
                            .fields("contest_name", field -> field)
                            .fields("edition_name", field -> field)
                            .fields("intro", field -> field)
                            .preTags(String.valueOf(HIGHLIGHT_START))
                            .postTags(String.valueOf(HIGHLIGHT_END))
                            .numberOfFragments(0));
            if (!searchAfter.isEmpty()) {
                search.searchAfter(searchAfter);
            }
            return search;
        });
    }

    private List<FieldValue> toFieldValues(List<Object> values) {
        List<FieldValue> result = new ArrayList<>();
        if (values == null) {
            return result;
        }
        for (Object value : values) {
            if (value instanceof Number number) {
                result.add(FieldValue.of(number.doubleValue()));
            } else {
                result.add(FieldValue.of(String.valueOf(value)));
            }
        }
        return result;
    }

    private Query term(String field, String value) {
        return Query.of(query -> query.term(term -> term
                .field(field)
                .value(FieldValue.of(value))
        ));
    }

    private SortOptions scoreSort() {
        return SortOptions.of(sort -> sort.score(score -> score.order(SortOrder.Desc)));
    }

    private SortOptions editionSort() {
        return SortOptions.of(sort -> sort.field(field -> field
                .field("edition_id")
                .order(SortOrder.Asc)
        ));
    }

    private String queryTimeout() {
        return properties.getQueryTimeout().toMillis() + "ms";
    }
}

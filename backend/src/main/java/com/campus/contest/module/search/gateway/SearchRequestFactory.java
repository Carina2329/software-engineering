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
    /**
     * 构造 completion suggester 请求。
     *
     * <p>这里故意设置 skipDuplicates=false。不同竞赛下可能存在同名届次，如果先按
     * 文本跳过重复，后续就无法按 edition_id 判断它们其实是不同业务对象。</p>
     *
     * @param prefix        联想前缀
     * @param candidateSize 超量候选数，必须足够大以抵消防权过滤和去重损耗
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

    /**
     * completion 只返回文档 ID 和评分，需要再批量取文档正文，
     * 才能生成 CONTEST/EDITION 的 type、business_id、text 和 contest_name。
     */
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
    /**
     * 对候选 ID 做二次安全过滤。
     *
     * <p>查询同时包含业务 ID 条件和 {@link SearchSecurityQueryBuilder} 生成的统一
     * 安全查询；terms 聚合只负责返回命中的业务 ID，因此同竞赛多个届次不会造成
     * 候选判断遗漏。</p>
     *
     * @param ids      候选业务 ID
     * @param field    contest_id 或 edition_id
     * @param criteria 当前用户访问条件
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
    /**
     * completion 不足时构造安全 fallback。
     *
     * <p>fallback 只搜索名称类字段，避免把简介里的普通词当成联想条目。
     * 安全 filter 与正式搜索完全共用，fallback 不会放宽权限。</p>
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

    /**
     * 构造 EP-110 正式搜索请求。
     *
     * <p>查询组成部分的顺序是：正文 multi_match + 安全 filter + 可选
     * level/category filter + 稳定排序 + 高亮 + 可选 search_after。
     * search_after 必须和完整排序字段一起使用。</p>
     */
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

    /** 将业务层的 Object 游标转换成 ES Java Client 的 FieldValue。 */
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

    /** 构造 keyword 精确筛选，例如 level 和 category。 */
    private Query term(String field, String value) {
        return Query.of(query -> query.term(term -> term
                .field(field)
                .value(FieldValue.of(value))
        ));
    }

    /** 第一排序字段：BM25 相关度从高到低。 */
    private SortOptions scoreSort() {
        return SortOptions.of(sort -> sort.score(score -> score.order(SortOrder.Desc)));
    }

    /** 第二排序字段：分数相同时按 edition_id 升序，保证 search_after 稳定。 */
    private SortOptions editionSort() {
        return SortOptions.of(sort -> sort.field(field -> field
                .field("edition_id")
                .order(SortOrder.Asc)
        ));
    }

    /** ES 的 timeout 参数要求带单位字符串，这里把 Duration 转成毫秒文本。 */
    private String queryTimeout() {
        return properties.getQueryTimeout().toMillis() + "ms";
    }
}

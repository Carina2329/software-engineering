package com.campus.contest.module.search;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.search.config.SearchElasticsearchProperties;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchRequestView;
import com.campus.contest.module.search.gateway.SearchRequestFactory;
import com.campus.contest.module.search.service.SearchSecurityQueryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-110 查询结构断言：在不连接 Elasticsearch 的情况下锁定
 * 字段权重、过滤条件、折叠、inner_hits、排序、高亮与超时。
 */
class SearchRequestFactoryTest {

    private SearchRequestFactory factory;

    @BeforeEach
    void setUp() {
        SearchElasticsearchProperties properties = new SearchElasticsearchProperties();
        properties.setAlias("contest_search_live");
        properties.setQueryTimeout(Duration.ofSeconds(5));
        factory = new SearchRequestFactory(new SearchSecurityQueryBuilder(), properties);
    }

    @Test
    @DisplayName("EP-110 只按冻结权重和顺序检索五个字段")
    void usesFrozenFieldWeights() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        Query multiMatch = request.query().bool().must().get(0);
        assertThat(multiMatch.isMultiMatch()).isTrue();
        assertThat(multiMatch.multiMatch().query()).isEqualTo("数学建模");
        assertThat(multiMatch.multiMatch().fields()).containsExactly(
                "contest_name^6",
                "edition_name^4",
                "category_name^3",
                "organizer^2",
                "intro^1"
        );
        assertThat(multiMatch.multiMatch().operator().jsonValue()).isEqualTo("or");
    }

    @Test
    @DisplayName("EP-110 level 与 category 作为 term 过滤，且与安全过滤并存")
    void appliesLevelAndCategoryFilters() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", "NATIONAL", "MATH_MODELING", 20, null),
                student()
        );

        List<Query> filters = request.query().bool().filter();
        assertThat(filters).hasSize(3);
        assertThat(filters.get(1).term().field()).isEqualTo("level");
        assertThat(filters.get(1).term().value().stringValue()).isEqualTo("NATIONAL");
        assertThat(filters.get(2).term().field()).isEqualTo("category");
        assertThat(filters.get(2).term().value().stringValue()).isEqualTo("MATH_MODELING");
        assertThat(filters.get(0).bool().filter()).isNotEmpty();
    }

    @Test
    @DisplayName("EP-110 未传筛选条件时只保留安全过滤")
    void omitsOptionalFilters() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.query().bool().filter()).hasSize(1);
    }

    @Test
    @DisplayName("EP-110 取消 collapse，改由服务层按当前页 contest_id 聚合")
    void doesNotCollapseAnymore() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.collapse()).isNull();
    }

    @Test
    @DisplayName("EP-109 fallback 使用同一安全过滤器，只匹配三个名称字段")
    void buildsFallbackSuggestRequestWithSecurityFilter() {
        SearchRequest request = factory.buildFallbackSuggestRequest("数学建模", 20, student());

        assertThat(request.size()).isEqualTo(20);
        assertThat(request.timeout()).isEqualTo("5000ms");
        assertThat(request.sort().get(0).isScore()).isTrue();
        assertThat(request.query().bool().filter()).hasSize(1);
        Query security = request.query().bool().filter().get(0);
        assertThat(security.bool().filter().get(0).terms().field()).isEqualTo("status");
        assertThat(security.bool().filter().get(1).bool().should()).hasSize(3);
        assertThat(request.query().bool().must().get(0).multiMatch().fields())
                .containsExactly("contest_name^6", "edition_name^4", "category_name^3");
    }

    @Test
    @DisplayName("EP-110 排序为 _score 降序、edition_id 升序，且多取一条判断下一页")
    void sortsAndOverFetchesOne() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.size()).isEqualTo(21);
        assertThat(request.sort()).hasSize(2);
        assertThat(request.sort().get(0).isScore()).isTrue();
        assertThat(request.sort().get(0).score().order()).isEqualTo(SortOrder.Desc);
        assertThat(request.sort().get(1).field().field()).isEqualTo("edition_id");
        assertThat(request.sort().get(1).field().order()).isEqualTo(SortOrder.Asc);
    }

    @Test
    @DisplayName("EP-110 高亮使用私有分隔符，只对三个字段取整段")
    void configuresHighlightTags() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.highlight().fields()).containsOnlyKeys(
                "contest_name", "edition_name", "intro"
        );
        assertThat(request.highlight().preTags()).containsExactly("\u0001");
        assertThat(request.highlight().postTags()).containsExactly("\u0002");
        assertThat(request.highlight().numberOfFragments()).isZero();
    }

    @Test
    @DisplayName("EP-110 游标原样进入 search_after，顺序为 _score 与 edition_id")
    void passesSearchAfterCursor() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, List.of(12.34d, "2001")),
                student()
        );

        List<FieldValue> searchAfter = request.searchAfter();
        assertThat(searchAfter).hasSize(2);
        assertThat(searchAfter.get(0).doubleValue()).isEqualTo(12.34d);
        assertThat(searchAfter.get(1).stringValue()).isEqualTo("2001");
    }

    @Test
    @DisplayName("EP-110 未传游标时不生成 search_after")
    void omitsSearchAfterWhenAbsent() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, List.of()),
                student()
        );

        assertThat(request.searchAfter()).isEmpty();
    }

    @Test
    @DisplayName("EP-110 请求带公共 query-timeout")
    void appliesQueryTimeout() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.timeout()).isEqualTo("5000ms");
    }

    @Test
    @DisplayName("EP-110 查询别名来自公共配置")
    void usesConfiguredAlias() {
        SearchRequest request = factory.build(
                new SearchRequestView("数学建模", null, null, 20, null),
                student()
        );

        assertThat(request.index()).containsExactly("contest_search_live");
    }

    private ContestAccessCriteria student() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(false);
        criteria.setViewerSchoolId(12L);
        criteria.setViewerProvinceCode(510000L);
        criteria.setEventIds(List.of());
        return criteria;
    }
}

package com.campus.contest.module.search;

import co.elastic.clients.elasticsearch._types.FieldValue;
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
 * 权限矩阵测试：分别对 EP-110 正式检索请求与 EP-109 候选二次过滤请求断言，
 * 证明两条链路真正挂上了同一安全过滤器，而不是只在 builder 层成立。
 */
class SearchPermissionMatrixTest {

    private static final List<String> FIRST_LEVEL_STATUSES = List.of(
            "REGISTERING", "SUBMITTING", "REVIEWING", "PUBLISHING", "ARCHIVED"
    );

    private SearchRequestFactory factory;

    @BeforeEach
    void setUp() {
        SearchElasticsearchProperties properties = new SearchElasticsearchProperties();
        properties.setAlias("contest_search_live");
        properties.setQueryTimeout(Duration.ofSeconds(5));
        factory = new SearchRequestFactory(new SearchSecurityQueryBuilder(), properties);
    }

    @Test
    @DisplayName("EP-109 与 EP-110 都排除 DRAFT 并保留五种可见状态")
    void draftIsExcludedOnBothEndpoints() {
        ContestAccessCriteria criteria = student();

        Query ep110Security = security(ep110(criteria));
        Query ep109Security = security(ep109(criteria, "contest_id"));

        assertThat(statusValues(ep110Security)).containsExactlyInAnyOrderElementsOf(FIRST_LEVEL_STATUSES);
        assertThat(statusValues(ep109Security)).containsExactlyInAnyOrderElementsOf(FIRST_LEVEL_STATUSES);
        assertThat(statusValues(ep110Security)).doesNotContain("DRAFT");
        assertThat(statusValues(ep109Security)).doesNotContain("DRAFT");
    }

    @Test
    @DisplayName("学生可见性矩阵：四类组合在两个接口上一致")
    void studentVisibilityMatrixAppliesToBothEndpoints() {
        ContestAccessCriteria none = student();
        ContestAccessCriteria school = student();
        school.setViewerSchoolId(12L);
        ContestAccessCriteria schoolProvince = student();
        schoolProvince.setViewerSchoolId(12L);
        schoolProvince.setViewerProvinceCode(510000L);
        ContestAccessCriteria full = student();
        full.setViewerSchoolId(12L);
        full.setViewerProvinceCode(510000L);
        full.setEventIds(List.of(2001L));

        assertVisibility(ep110(none), 1);
        assertVisibility(ep109(none, "contest_id"), 1);
        assertVisibility(ep110(school), 2);
        assertVisibility(ep109(school, "contest_id"), 2);
        assertVisibility(ep110(schoolProvince), 3);
        assertVisibility(ep109(schoolProvince, "edition_id"), 3);
        assertVisibility(ep110(full), 4);
        assertVisibility(ep109(full, "edition_id"), 4);
    }

    @Test
    @DisplayName("管理员矩阵：全局、组织省份赛事、空范围在两个接口上一致")
    void managerScopeMatrixAppliesToBothEndpoints() {
        ContestAccessCriteria global = globalManager();
        assertThat(security(ep110(global)).isMatchAll()).isTrue();
        assertThat(security(ep109(global, "contest_id")).isMatchAll()).isTrue();

        ContestAccessCriteria scoped = manager();
        scoped.setOrganizationIds(List.of(5001L));
        scoped.setProvinceCodes(List.of(430000L));
        scoped.setEventIds(List.of(2001L));
        List<Query> ep110Scope = security(ep110(scoped)).bool().should();
        List<Query> ep109Scope = security(ep109(scoped, "contest_id")).bool().should();
        assertThat(ep110Scope).hasSize(3);
        assertThat(ep109Scope).hasSize(3);
        assertThat(ep110Scope.get(0).terms().field()).isEqualTo("owner_org_id");
        assertThat(ep109Scope.get(1).terms().field()).isEqualTo("province_code");
        assertThat(ep109Scope.get(2).terms().field()).isEqualTo("edition_id");

        ContestAccessCriteria empty = manager();
        assertThat(security(ep110(empty)).isMatchNone()).isTrue();
        assertThat(security(ep109(empty, "contest_id")).isMatchNone()).isTrue();
    }

    @Test
    @DisplayName("EP-109 候选过滤使用 terms 聚合，按 business_id 返回全部可见值")
    void candidateFilterUsesAggregation() {
        SearchRequest request = ep109(student(), "edition_id");

        assertThat(request.size()).isZero();
        assertThat(request.aggregations()).containsKey(SearchRequestFactory.VISIBLE_IDS_AGGREGATION);
        var terms = request.aggregations()
                .get(SearchRequestFactory.VISIBLE_IDS_AGGREGATION)
                .terms();
        assertThat(terms.field()).isEqualTo("edition_id");
        assertThat(terms.size()).isEqualTo(2);
        assertThat(request.query().bool().filter()).hasSize(2);
    }

    @Test
    @DisplayName("EP-109 与 EP-110 请求都带公共 query-timeout")
    void bothEndpointsUseQueryTimeout() {
        assertThat(ep110(student()).timeout()).isEqualTo("5000ms");
        assertThat(ep109(student(), "contest_id").timeout()).isEqualTo("5000ms");
    }

    private SearchRequest ep110(ContestAccessCriteria criteria) {
        return factory.build(new SearchRequestView("数学建模", null, null, 20, null), criteria);
    }

    private SearchRequest ep109(ContestAccessCriteria criteria, String field) {
        return factory.buildVisibleIdsRequest(List.of("1001", "2001"), field, criteria);
    }

    private Query security(SearchRequest request) {
        List<Query> filters = request.query().bool().filter();
        assertThat(filters).isNotEmpty();
        return filters.get(0);
    }

    private void assertVisibility(SearchRequest request, int expectedBranches) {
        Query security = security(request);
        List<Query> securityFilters = security.bool().filter();
        assertThat(securityFilters).hasSize(2);
        assertThat(securityFilters.get(0).terms().field()).isEqualTo("status");
        List<Query> visibility = securityFilters.get(1).bool().should();
        assertThat(visibility).hasSize(expectedBranches);
        assertThat(visibility.get(0).term().field()).isEqualTo("visibility");
        assertThat(visibility.get(0).term().value().stringValue()).isEqualTo("PUBLIC");
    }

    private List<String> statusValues(Query security) {
        Query statusTerms = security.bool().filter().get(0);
        assertThat(statusTerms.terms().field()).isEqualTo("status");
        return statusTerms.terms().terms().value().stream()
                .map(FieldValue::stringValue)
                .toList();
    }

    private ContestAccessCriteria student() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(false);
        criteria.setGlobal(false);
        criteria.setEventIds(List.of());
        return criteria;
    }

    private ContestAccessCriteria manager() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(new java.util.ArrayList<>());
        criteria.setProvinceCodes(new java.util.ArrayList<>());
        criteria.setEventIds(new java.util.ArrayList<>());
        return criteria;
    }

    private ContestAccessCriteria globalManager() {
        ContestAccessCriteria criteria = manager();
        criteria.setGlobal(true);
        return criteria;
    }
}

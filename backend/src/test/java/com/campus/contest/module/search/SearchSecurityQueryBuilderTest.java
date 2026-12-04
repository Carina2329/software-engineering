package com.campus.contest.module.search;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.search.service.SearchSecurityQueryBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 校验 EP-109 与 EP-110 共用的唯一安全过滤器。
 */
class SearchSecurityQueryBuilderTest {

    private final SearchSecurityQueryBuilder builder = new SearchSecurityQueryBuilder();

    @Test
    @DisplayName("普通学生无学校时只返回 PUBLIC，并限制可见状态白名单")
    void ordinaryUserWithoutSchoolOnlySeesPublic() {
        ContestAccessCriteria criteria = ordinaryCriteria();

        Query query = builder.build(criteria);

        List<Query> filters = query.bool().filter();
        assertThat(filters).hasSize(2);
        List<String> statuses = termValues(filters.get(0), "status");
        assertThat(statuses).containsExactlyInAnyOrder(
                "REGISTERING", "SUBMITTING", "REVIEWING", "PUBLISHING", "ARCHIVED"
        );
        assertThat(statuses).doesNotContain("DRAFT");

        List<Query> visibility = filters.get(1).bool().should();
        assertThat(visibility).hasSize(1);
        assertThat(termValue(visibility.get(0), "visibility")).isEqualTo("PUBLIC");
    }

    @Test
    @DisplayName("普通学生带学校、省份和赛事授权时组合四类可见性")
    void ordinaryUserWithScopeCombinesVisibilityBranches() {
        ContestAccessCriteria criteria = ordinaryCriteria();
        criteria.setViewerSchoolId(12L);
        criteria.setViewerProvinceCode(510000L);
        criteria.setEventIds(List.of(2001L, 2002L));

        Query query = builder.build(criteria);

        List<Query> visibility = query.bool().filter().get(1).bool().should();
        assertThat(visibility).hasSize(4);
        assertThat(termValue(visibility.get(0), "visibility")).isEqualTo("PUBLIC");

        List<Query> school = visibility.get(1).bool().filter();
        assertThat(termValue(school.get(0), "visibility")).isEqualTo("SCHOOL");
        assertThat(termValue(school.get(1), "school_id")).isEqualTo("12");

        List<Query> province = visibility.get(2).bool().filter();
        assertThat(termValue(province.get(0), "visibility")).isEqualTo("PROVINCE");
        assertThat(termValue(province.get(1), "province_code")).isEqualTo("510000");

        List<Query> unlisted = visibility.get(3).bool().filter();
        assertThat(termValue(unlisted.get(0), "visibility")).isEqualTo("UNLISTED");
        assertThat(termValues(unlisted.get(1), "edition_id"))
                .containsExactlyInAnyOrder("2001", "2002");
    }

    @Test
    @DisplayName("全局管理员不附加组织范围过滤")
    void globalManagerHasNoScopeFilter() {
        ContestAccessCriteria criteria = managerCriteria();
        criteria.setGlobal(true);

        Query query = builder.build(criteria);

        assertThat(query.isMatchAll()).isTrue();
    }

    @Test
    @DisplayName("组织、省份和赛事管理员按 EffectiveScope 过滤")
    void scopedManagerUsesEffectiveScope() {
        ContestAccessCriteria criteria = managerCriteria();
        criteria.setOrganizationIds(List.of(5001L));
        criteria.setProvinceCodes(List.of(430000L));
        criteria.setEventIds(List.of(2001L));

        Query query = builder.build(criteria);

        List<Query> scope = query.bool().should();
        assertThat(scope).hasSize(3);
        assertThat(termValues(scope.get(0), "owner_org_id")).containsExactly("5001");
        assertThat(termValues(scope.get(1), "province_code")).containsExactly("430000");
        assertThat(termValues(scope.get(2), "edition_id")).containsExactly("2001");
    }

    @Test
    @DisplayName("管理员范围为空时不返回任何文档")
    void scopedManagerWithoutScopeSeesNothing() {
        Query query = builder.build(managerCriteria());

        assertThat(query.isMatchNone()).isTrue();
    }

    @Test
    @DisplayName("管理员不使用普通学生状态白名单")
    void managerDoesNotApplyOrdinaryStatusWhitelist() {
        ContestAccessCriteria criteria = managerCriteria();
        criteria.setGlobal(true);

        String rendered = builder.build(criteria).toString();

        assertThat(rendered).doesNotContain("REGISTERING");
    }

    private ContestAccessCriteria ordinaryCriteria() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(false);
        criteria.setGlobal(false);
        return criteria;
    }

    private ContestAccessCriteria managerCriteria() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(new ArrayList<>());
        criteria.setProvinceCodes(new ArrayList<>());
        criteria.setEventIds(new ArrayList<>());
        return criteria;
    }

    private String termValue(Query query, String field) {
        assertThat(query.isTerm()).as("term query for " + field).isTrue();
        assertThat(query.term().field()).isEqualTo(field);
        return query.term().value().stringValue();
    }

    private List<String> termValues(Query query, String field) {
        assertThat(query.isTerms()).as("terms query for " + field).isTrue();
        assertThat(query.terms().field()).isEqualTo(field);
        return query.terms().terms().value().stream()
                .map(FieldValue::stringValue)
                .toList();
    }
}

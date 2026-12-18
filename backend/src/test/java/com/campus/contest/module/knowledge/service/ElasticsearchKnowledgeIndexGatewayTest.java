package com.campus.contest.module.knowledge.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.json.JsonpUtils;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 知识库五种 scope 的可见性过滤测试。
 *
 * <p>覆盖 GLOBAL / PROVINCE / CONTEST / EDITION / SCHOOL 的命中条件、
 * 届次上下文的 AND 条件，以及不同角色之间的越权边界。</p>
 */
class ElasticsearchKnowledgeIndexGatewayTest {

    private final JacksonJsonpMapper mapper = new JacksonJsonpMapper();
    private final ElasticsearchKnowledgeIndexGateway gateway = new ElasticsearchKnowledgeIndexGateway(
            mock(ElasticsearchClient.class),
            mock(AiProperties.class)
    );

    @Test
    void student_sees_global_public_own_school_own_province_and_current_edition() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);
        criteria.setViewerProvinceCode(510000L);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).contains("SCHOOL", "school_id", "1001");
        assertThat(json).contains("PROVINCE", "province_code", "510000");
        assertThat(json).contains("CONTEST", "EDITION", "edition_id", "12");
    }

    @Test
    void student_without_school_or_province_only_sees_global_and_current_edition() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC", "CONTEST", "EDITION", "12");
        assertThat(json).doesNotContain("\"school_id\"", "\"province_code\"");
    }

    @Test
    void student_without_edition_context_has_no_contest_or_edition_scope() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, null), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC", "SCHOOL", "1001");
        assertThat(json).doesNotContain("\"CONTEST\"", "\"EDITION\"");
    }

    @Test
    void non_global_manager_only_sees_authorized_organization_province_and_edition() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(List.of(5001L));
        criteria.setProvinceCodes(List.of(510000L));
        criteria.setEventIds(List.of(12L));

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).contains("CONTEST", "owner_org_id", "5001");
        assertThat(json).contains("PROVINCE", "province_code", "510000");
        assertThat(json).contains("EDITION", "12");
        assertThat(json).doesNotContain("\"school_id\"");
    }

    @Test
    void non_global_manager_without_scope_still_reads_global_public_only() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, null), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).doesNotContain("\"CONTEST\"", "\"PROVINCE\"", "\"EDITION\"", "\"SCHOOL\"");
    }

    @Test
    void global_manager_is_not_restricted_by_scope_filter() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(true);

        Query scope = scopeFilter(criteria, 12L);

        assertThat(scope.isMatchAll()).isTrue();
    }

    @Test
    void edition_context_is_an_and_condition_with_scope_visibility() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);

        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名截止时间", List.of(), criteria, 12L, 5));

        assertThat(filters).hasSize(2);
        String scopeJson = JsonpUtils.toJsonString(filters.get(0), mapper);
        String editionJson = JsonpUtils.toJsonString(filters.get(1), mapper);
        assertThat(scopeJson).contains("GLOBAL", "SCHOOL", "1001");
        assertThat(editionJson).contains("edition_id", "12");
        // 届次上下文同时允许与届次无关（没有 edition_id 字段）的文档。
        assertThat(editionJson).contains("exists");
    }

    @Test
    void no_edition_context_keeps_single_scope_filter() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerProvinceCode(510000L);

        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名规则", List.of(), criteria, null, 5));

        assertThat(filters).hasSize(1);
    }

    private Query scopeFilter(ContestAccessCriteria criteria, Long editionId) {
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名截止时间", List.of(), criteria, editionId, 5));
        return filters.get(0);
    }
}

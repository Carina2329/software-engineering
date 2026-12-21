package com.campus.contest.module.knowledge.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.json.JsonpUtils;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 知识库五种 scope 的可见性过滤测试。
 *
 * <p>除了结构断言，还用一个最小 Query 求值器对样例文档做实际组合命中判定，
 * 避免只检查 JSON 中是否出现字段名。</p>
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

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L, 5L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).contains("SCHOOL", "school_id", "1001");
        assertThat(json).contains("PROVINCE", "province_code", "510000");
        assertThat(json).contains("CONTEST", "EDITION", "edition_id", "12", "contest_id", "5");
    }

    @Test
    void student_without_school_or_province_only_sees_global_and_current_edition() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L, 5L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC", "CONTEST", "EDITION", "12", "5");
        assertThat(json).doesNotContain("\"school_id\"", "\"province_code\"");
    }

    @Test
    void student_without_edition_context_has_no_contest_or_edition_scope() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, null, null), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC", "SCHOOL", "1001");
        assertThat(json).doesNotContain("\"CONTEST\"", "\"EDITION\"");
    }

    @Test
    void non_global_manager_only_sees_authorized_organization_province_edition_and_school() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(List.of(5001L));
        criteria.setProvinceCodes(List.of(510000L));
        criteria.setEventIds(List.of(12L));
        criteria.setViewerSchoolId(1001L);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, 12L, 5L), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).contains("CONTEST", "owner_org_id", "5001");
        assertThat(json).contains("PROVINCE", "province_code", "510000");
        assertThat(json).contains("EDITION", "12");
        assertThat(json).contains("SCHOOL", "school_id", "1001");
    }

    @Test
    void non_global_manager_without_scope_still_reads_global_public_only() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);

        String json = JsonpUtils.toJsonString(scopeFilter(criteria, null, null), mapper);

        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).doesNotContain("\"CONTEST\"", "\"PROVINCE\"", "\"EDITION\"", "\"SCHOOL\"");
    }

    @Test
    void global_manager_is_not_restricted_by_scope_filter() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(true);

        Query scope = scopeFilter(criteria, 12L, 5L);

        assertThat(scope.isMatchAll()).isTrue();
    }

    @Test
    void edition_context_is_an_and_condition_with_scope_visibility() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);

        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名截止时间", List.of(), criteria, 12L, 5L, 5));

        assertThat(filters).hasSizeGreaterThanOrEqualTo(2);
        String scopeJson = JsonpUtils.toJsonString(filters.get(0), mapper);
        String editionJson = JsonpUtils.toJsonString(filters.get(filters.size() - 1), mapper);
        assertThat(scopeJson).contains("GLOBAL", "SCHOOL", "1001");
        assertThat(editionJson).contains("edition_id", "12");
        assertThat(editionJson).contains("exists");
    }

    @Test
    void no_edition_context_keeps_scope_filter() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerProvinceCode(510000L);

        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名规则", List.of(), criteria, null, null, 5));

        assertThat(filters).hasSizeGreaterThanOrEqualTo(1);
    }

    @Test
    void non_global_manager_actually_hits_own_school_documents() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(List.of(5001L));
        criteria.setProvinceCodes(List.of(510000L));
        criteria.setEventIds(List.of(12L));
        criteria.setViewerSchoolId(1001L);
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名规则", List.of(), criteria, 12L, 5L, 5));

        assertThat(matches(filters, Map.of("scope_type", "SCHOOL", "school_id", "1001"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "SCHOOL", "school_id", "2002"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "CONTEST", "owner_org_id", "5001"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "CONTEST", "owner_org_id", "5002"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "PROVINCE", "province_code", "510000"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "PROVINCE", "province_code", "440000"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "EDITION", "edition_id", "12"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "EDITION", "edition_id", "9"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "GLOBAL", "visibility", "PUBLIC"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "GLOBAL", "visibility", "SCHOOL"))).isFalse();
    }

    @Test
    void student_actually_hits_contest_document_with_only_contest_id() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);
        criteria.setViewerProvinceCode(510000L);
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名规则", List.of(), criteria, 12L, 5L, 5));

        // 该文档只有 contest_id，没有 edition_id，仍应通过当前届次所属竞赛命中。
        assertThat(matches(filters, Map.of("scope_type", "CONTEST", "contest_id", "5"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "CONTEST", "contest_id", "6"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "EDITION", "edition_id", "12"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "EDITION", "edition_id", "9"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "SCHOOL", "school_id", "1001"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "SCHOOL", "school_id", "2002"))).isFalse();
        assertThat(matches(filters, Map.of("scope_type", "GLOBAL", "visibility", "PUBLIC"))).isTrue();
        assertThat(matches(filters, Map.of("scope_type", "GLOBAL", "visibility", "SCHOOL"))).isFalse();
    }

    @Test
    void unpublished_or_out_of_window_documents_are_not_searchable() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名规则", List.of(), criteria, 12L, 5L, 5));

        assertThat(matches(filters, Map.of(
                "scope_type", "GLOBAL", "visibility", "PUBLIC", "status", "READY"))).isFalse();
        assertThat(matches(filters, Map.of(
                "scope_type", "GLOBAL", "visibility", "PUBLIC",
                "effective_from", "2099-01-01T00:00:00+08:00"))).isFalse();
        assertThat(matches(filters, Map.of(
                "scope_type", "GLOBAL", "visibility", "PUBLIC",
                "effective_to", "2020-01-01T00:00:00+08:00"))).isFalse();
        assertThat(matches(filters, Map.of(
                "scope_type", "GLOBAL", "visibility", "PUBLIC",
                "effective_from", "2026-01-01T00:00:00+08:00",
                "effective_to", "2099-01-01T00:00:00+08:00"))).isTrue();
    }

    private Query scopeFilter(ContestAccessCriteria criteria, Long editionId, Long contestId) {
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名截止时间", List.of(), criteria, editionId, contestId, 5));
        return filters.get(0);
    }

    private boolean matches(List<Query> filters, Map<String, Object> document) {
        Map<String, Object> doc = new LinkedHashMap<>(document);
        doc.putIfAbsent("status", "PUBLISHED");
        doc.putIfAbsent("effective_from", "2026-01-01T00:00:00+08:00");
        return filters.stream().allMatch(query -> matches(query, doc));
    }

    private boolean matches(Query query, Map<String, Object> doc) {
        if (query.isMatchAll()) {
            return true;
        }
        if (query.isMatchNone()) {
            return false;
        }
        if (query.isTerm()) {
            String field = query.term().field();
            return String.valueOf(doc.get(field)).equals(query.term().value().stringValue());
        }
        if (query.isTerms()) {
            String field = query.terms().field();
            Set<String> values = query.terms().terms().value().stream()
                    .map(FieldValue::stringValue)
                    .collect(Collectors.toSet());
            return values.contains(String.valueOf(doc.get(field)));
        }
        if (query.isExists()) {
            return doc.get(query.exists().field()) != null;
        }
        if (query.isRange()) {
            try {
                var range = query.range();
                Object raw = doc.get(range.field());
                if (raw == null) {
                    return false;
                }
                java.time.OffsetDateTime value = java.time.OffsetDateTime.parse(String.valueOf(raw));
                boolean matched = true;
                if (range.lte() != null) {
                    matched = !value.isAfter(parseTime(range.lte()));
                }
                if (range.gte() != null) {
                    matched = matched && !value.isBefore(parseTime(range.gte()));
                }
                return matched;
            } catch (Exception exception) {
                return false;
            }
        }
        if (query.isBool()) {
            var bool = query.bool();
            boolean matched = bool.filter().stream().allMatch(item -> matches(item, doc))
                    && bool.must().stream().allMatch(item -> matches(item, doc))
                    && bool.mustNot().stream().noneMatch(item -> matches(item, doc));
            if (!bool.should().isEmpty()) {
                matched = matched && bool.should().stream().anyMatch(item -> matches(item, doc));
            }
            return matched;
        }
        throw new IllegalArgumentException("unsupported query type: " + query);
    }

    private java.time.OffsetDateTime parseTime(Object raw) {
        return java.time.OffsetDateTime.parse(String.valueOf(raw).replace("\"", ""));
    }
}

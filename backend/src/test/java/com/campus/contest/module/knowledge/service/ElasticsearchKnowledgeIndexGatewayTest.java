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
 * 不同角色检索知识库时的可见性过滤测试。
 */
class ElasticsearchKnowledgeIndexGatewayTest {

    private final JacksonJsonpMapper mapper = new JacksonJsonpMapper();
    private final ElasticsearchKnowledgeIndexGateway gateway = new ElasticsearchKnowledgeIndexGateway(
            mock(ElasticsearchClient.class),
            new com.campus.contest.module.search.service.SearchSecurityQueryBuilder(),
            mock(AiProperties.class)
    );

    @Test
    void student_with_school_sees_public_and_own_school_docs_only() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setViewerSchoolId(1001L);
        criteria.setViewerProvinceCode(510000L);

        Query security = securityFilter(criteria);
        String json = JsonpUtils.toJsonString(security, mapper);

        assertThat(security.isBool()).isTrue();
        assertThat(json).contains("PUBLIC", "SCHOOL", "PROVINCE", "1001", "510000");
        assertThat(json).doesNotContain("UNLISTED");
        assertThat(json).contains("REGISTERING", "SUBMITTING", "REVIEWING", "PUBLISHING");
    }

    @Test
    void student_without_school_only_sees_public_docs() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();

        Query security = securityFilter(criteria);
        String json = JsonpUtils.toJsonString(security, mapper);

        assertThat(json).contains("PUBLIC");
        assertThat(json).doesNotContain("\"SCHOOL\"", "\"PROVINCE\"", "UNLISTED");
    }

    @Test
    void non_global_manager_also_sees_global_public_knowledge_docs() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);
        criteria.setOrganizationIds(List.of(5001L));
        criteria.setProvinceCodes(List.of(510000L));

        Query security = securityFilter(criteria);
        String json = JsonpUtils.toJsonString(security, mapper);

        assertThat(security.isBool()).isTrue();
        assertThat(security.bool().should()).hasSize(2);
        assertThat(json).contains("GLOBAL", "PUBLIC", "owner_org_id", "5001", "province_code", "510000");
    }

    @Test
    void non_global_manager_with_empty_scope_can_still_read_global_public_docs() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(false);

        Query security = securityFilter(criteria);
        String json = JsonpUtils.toJsonString(security, mapper);

        assertThat(security.isBool()).isTrue();
        assertThat(json).contains("GLOBAL", "PUBLIC");
        assertThat(json).contains("match_none");
    }

    @Test
    void global_manager_is_not_restricted_by_security_filter() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(true);

        Query security = securityFilter(criteria);

        assertThat(security.isMatchAll()).isTrue();
    }

    private Query securityFilter(ContestAccessCriteria criteria) {
        List<Query> filters = gateway.buildFilters(
                new KnowledgeSearchQuery("报名截止时间", List.of(), criteria, null, 5));
        assertThat(filters).hasSize(2);
        return filters.get(0);
    }
}

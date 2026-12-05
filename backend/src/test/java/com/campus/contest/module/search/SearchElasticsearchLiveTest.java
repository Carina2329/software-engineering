package com.campus.contest.module.search;

import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.search.config.SearchElasticsearchConfig;
import com.campus.contest.module.search.config.SearchElasticsearchProperties;
import com.campus.contest.module.search.gateway.ContestSearchGateway;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchHit;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchRequestView;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SuggestCandidate;
import com.campus.contest.module.search.gateway.ElasticsearchContestSearchGateway;
import com.campus.contest.module.search.gateway.SearchRequestFactory;
import com.campus.contest.module.search.service.SearchSecurityQueryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 真实 Elasticsearch 联调测试。
 *
 * 需要组员 A 已完成全量导入并设置 RUN_SEARCH_ES_TESTS=true，
 * 默认不执行，避免在没有索引的环境下产生误报。
 */
@EnabledIfEnvironmentVariable(named = "RUN_SEARCH_ES_TESTS", matches = "true")
@SpringBootTest(
        classes = SearchElasticsearchLiveTest.TestApplication.class,
        properties = "spring.main.web-application-type=none"
)
class SearchElasticsearchLiveTest {

    @Autowired
    private ContestSearchGateway searchGateway;

    @Test
    void suggestAndSearchReturnRealDocuments() {
        List<SuggestCandidate> candidates = searchGateway.suggest("全国", 20);
        assertThat(candidates)
                .as("需要组员 A 已导入真实中文索引数据")
                .isNotEmpty();
        assertThat(candidates)
                .allSatisfy(candidate -> {
                    assertThat(candidate.type()).isIn("CONTEST", "EDITION");
                    assertThat(candidate.businessId()).isNotBlank();
                    assertThat(candidate.text()).isNotBlank();
                    if ("EDITION".equals(candidate.type())) {
                        assertThat(candidate.contestName()).isNotBlank();
                    }
                });

        List<SearchHit> hits = searchGateway.search(
                new SearchRequestView("全国", null, null, 10, List.of()),
                globalManager()
        ).hits();
        assertThat(hits).isNotEmpty();
        assertThat(hits).allSatisfy(hit -> {
            assertThat(hit.contestId()).isNotBlank();
            assertThat(hit.editionId()).isNotBlank();
            assertThat(hit.matchedEditions()).hasSizeLessThanOrEqualTo(10);
        });
        assertThat(hits).anySatisfy(hit ->
                assertThat(hit.highlightFragments()).isNotEmpty());
    }

    @Test
    void visibleFiltersUseSameSecurityCondition() {
        List<SuggestCandidate> candidates = searchGateway.suggest("全国", 20);
        List<String> contestIds = candidates.stream()
                .filter(candidate -> "CONTEST".equals(candidate.type()))
                .map(SuggestCandidate::businessId)
                .distinct()
                .toList();
        if (contestIds.isEmpty()) {
            return;
        }
        List<String> visible = searchGateway.filterVisibleContests(contestIds, globalManager());
        assertThat(visible).isSubsetOf(contestIds);
    }

    private ContestAccessCriteria globalManager() {
        ContestAccessCriteria criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(true);
        return criteria;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
            "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"
    })
    @Import({
            SearchElasticsearchProperties.class,
            SearchElasticsearchConfig.class,
            SearchSecurityQueryBuilder.class,
            SearchRequestFactory.class,
            ElasticsearchContestSearchGateway.class
    })
    static class TestApplication {

        @Bean
        ContestAuthorizationService contestAuthorizationService() {
            return mock(ContestAuthorizationService.class);
        }
    }
}

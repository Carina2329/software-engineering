package com.campus.contest.module.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.search.gateway.ContestSearchGateway.SearchRequestView;
import com.campus.contest.module.search.gateway.ElasticsearchContestSearchGateway;
import com.campus.contest.module.search.gateway.SearchDocument;
import com.campus.contest.module.search.gateway.SearchRequestFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 网关装配测试：确认 EP-109 的候选生成、二次过滤与 EP-110 的正式检索
 * 都通过 SearchRequestFactory 构造请求，而不是绕过安全过滤器直接查询。
 */
@ExtendWith(MockitoExtension.class)
class SearchGatewayWiringTest {

    @Mock
    private ElasticsearchClient elasticsearchClient;
    @Mock
    private SearchRequestFactory searchRequestFactory;

    private ElasticsearchContestSearchGateway gateway;
    private ContestAccessCriteria criteria;

    @BeforeEach
    void setUp() {
        gateway = new ElasticsearchContestSearchGateway(elasticsearchClient, searchRequestFactory);
        criteria = new ContestAccessCriteria();
        criteria.setManager(true);
        criteria.setGlobal(true);
    }

    @Test
    @DisplayName("EP-109 候选生成走工厂请求，不直接拼查询")
    void suggestUsesFactoryRequest() throws IOException {
        SearchRequest request = SearchRequest.of(search -> search.index("contest_search_live"));
        when(searchRequestFactory.buildSuggestRequest("数学", 20)).thenReturn(request);
        when(elasticsearchClient.search(any(SearchRequest.class), eq(Void.class)))
                .thenThrow(new IOException("es down"));

        assertThatThrownBy(() -> gateway.suggest("数学", 20))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR.getCode()));
        verify(searchRequestFactory).buildSuggestRequest("数学", 20);
    }

    @Test
    @DisplayName("EP-109 二次过滤走工厂的安全过滤 + 聚合请求")
    void candidateFilterUsesFactoryRequest() throws IOException {
        SearchRequest request = SearchRequest.of(search -> search.index("contest_search_live"));
        when(searchRequestFactory.buildVisibleIdsRequest(
                List.of("1001"), "contest_id", criteria)).thenReturn(request);
        when(elasticsearchClient.search(any(SearchRequest.class), eq(Void.class)))
                .thenThrow(new IOException("es down"));

        assertThatThrownBy(() -> gateway.filterVisibleContests(List.of("1001"), criteria))
                .isInstanceOf(BizException.class);
        verify(searchRequestFactory).buildVisibleIdsRequest(
                List.of("1001"), "contest_id", criteria);
    }

    @Test
    @DisplayName("EP-110 正式检索走工厂请求并映射文档")
    void searchUsesFactoryRequest() throws IOException {
        SearchRequestView view = new SearchRequestView("数学建模", null, null, 20, null);
        SearchRequest request = SearchRequest.of(search -> search.index("contest_search_live"));
        when(searchRequestFactory.build(view, criteria)).thenReturn(request);
        when(elasticsearchClient.search(any(SearchRequest.class), eq(SearchDocument.class)))
                .thenThrow(new IOException("es down"));

        assertThatThrownBy(() -> gateway.search(view, criteria))
                .isInstanceOf(BizException.class);
        verify(searchRequestFactory).build(view, criteria);
    }

    @Test
    @DisplayName("EP-109 fallback 走工厂的安全过滤器请求")
    void fallbackUsesFactoryRequest() throws IOException {
        SearchRequest request = SearchRequest.of(search -> search.index("contest_search_live"));
        when(searchRequestFactory.buildFallbackSuggestRequest("数学建模", 20, criteria))
                .thenReturn(request);
        when(elasticsearchClient.search(any(SearchRequest.class), eq(SearchDocument.class)))
                .thenThrow(new IOException("es down"));

        assertThatThrownBy(() -> gateway.fallbackSuggest("数学建模", 20, criteria))
                .isInstanceOf(BizException.class);
        verify(searchRequestFactory).buildFallbackSuggestRequest("数学建模", 20, criteria);
    }
}

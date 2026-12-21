package com.campus.contest.module.knowledge.service;

import com.campus.contest.ai.client.EmbeddingClient;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.module.knowledge.model.KnowledgeRetrievalResult;
import com.campus.contest.module.knowledge.model.KnowledgeSearchHit;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeRetrievalServiceTest {

    @Mock
    private KnowledgeIndexGateway indexGateway;
    @Mock
    private EmbeddingClient embeddingClient;
    @Mock
    private ContestAuthorizationService authorizationService;
    @Mock
    private EditionService editionService;
    @Mock
    private AiProperties properties;

    private KnowledgeRetrievalService service;

    @BeforeEach
    void setUp() {
        lenient().when(properties.getTopK()).thenReturn(2);
        lenient().when(properties.getMinKeywordCoverage()).thenReturn(0.66d);
        lenient().when(authorizationService.currentAccessCriteria()).thenReturn(new ContestAccessCriteria());
        service = new KnowledgeRetrievalService(
                indexGateway, embeddingClient, authorizationService, editionService, properties);
    }

    @Test
    void fuses_bm25_and_vector_by_rrf_and_assigns_citation_ids() {
        when(embeddingClient.embed(any())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        KnowledgeSearchHit hitA = hit("k1", "报名截止时间为 2027 年 1 月 14 日。");
        KnowledgeSearchHit hitB = hit("k2", "每队人数不超过 5 人。");
        when(indexGateway.search(any(KnowledgeSearchQuery.class))).thenReturn(
                new KnowledgeSearchResult(List.of(hitA, hitB), List.of(hitB, hitA))
        );

        KnowledgeRetrievalResult result = service.retrieve("报名截止时间", 1L);
        assertThat(result.sufficient()).isTrue();
        assertThat(result.chunks()).hasSize(2);
        assertThat(result.chunks().get(0).citationId()).isEqualTo("c1");
        assertThat(result.chunks().get(0).content()).contains("报名截止时间");
    }

    @Test
    void falls_back_to_bm25_when_embedding_fails() {
        when(embeddingClient.embed(any())).thenThrow(new RuntimeException("embed down"));
        KnowledgeSearchHit hit = hit("k1", "报名截止时间为 2027 年 1 月 14 日。");
        when(indexGateway.search(any(KnowledgeSearchQuery.class))).thenReturn(
                new KnowledgeSearchResult(List.of(hit), List.of())
        );

        KnowledgeRetrievalResult result = service.retrieve("报名截止时间", 1L);
        assertThat(result.sufficient()).isTrue();
        assertThat(result.chunks()).hasSize(1);
    }

    @Test
    void marks_insufficient_when_no_results() {
        when(embeddingClient.embed(any())).thenReturn(List.of(new float[]{0.1f}));
        when(indexGateway.search(any(KnowledgeSearchQuery.class))).thenReturn(KnowledgeSearchResult.empty());

        KnowledgeRetrievalResult result = service.retrieve("保研加分政策", 1L);
        assertThat(result.sufficient()).isFalse();
        assertThat(result.chunks()).isEmpty();
    }

    @Test
    void question_words_do_not_lower_keyword_coverage() {
        when(embeddingClient.embed(any())).thenReturn(List.of(new float[]{0.1f}));
        KnowledgeSearchHit hit = hit("k1", "登录平台进入“竞赛报名”页面，点击立即报名。报名入口仅在报名开放期间可见。");
        when(indexGateway.search(any(KnowledgeSearchQuery.class))).thenReturn(
                new KnowledgeSearchResult(List.of(hit), List.of())
        );

        KnowledgeRetrievalResult result = service.retrieve("报名入口在哪里？", 1L);
        assertThat(result.sufficient()).isTrue();
        assertThat(result.chunks()).hasSize(1);
    }

    private KnowledgeSearchHit hit(String id, String content) {
        return new KnowledgeSearchHit(id, 1L, 1, 1, "报名章程", "第一章", 1, content, 1.0d,
                "2026-09-01T00:00:00");
    }
}

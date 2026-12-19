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
import com.campus.contest.module.knowledge.model.RetrievedChunk;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 知识库混合检索：BM25 + kNN 双路召回，Java 侧 1/(60+rank) 融合，取 top5。
 * v1 不接 Reranker；证据不足时返回 sufficient=false 让上层拒答。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeRetrievalService {

    private static final int RRF_K = 60;

    /**
     * 疑问/指代类二元词，只承担提问结构、不携带领域信息。
     * 计入覆盖率会让「报名入口在哪里？」这类问题被误判为证据不足。
     */
    private static final Set<String> QUESTION_BIGRAMS = Set.of(
            "在哪", "哪里", "哪个", "哪些", "什么", "怎么", "怎样", "如何", "是否",
            "多少", "几个", "请问", "一下", "这个", "那个", "我们", "你们", "他们",
            "还能", "由谁", "有没", "有吗"
    );

    private final KnowledgeIndexGateway indexGateway;
    private final EmbeddingClient embeddingClient;
    private final ContestAuthorizationService contestAuthorizationService;
    private final EditionService editionService;
    private final AiProperties properties;

    public KnowledgeRetrievalResult retrieve(String query, Long editionId) {
        if (query == null || query.isBlank()) {
            return KnowledgeRetrievalResult.empty("问题为空");
        }
        ContestAccessCriteria criteria = contestAuthorizationService.currentAccessCriteria();
        int topK = Math.max(1, properties.getTopK());
        int candidateK = Math.max(topK * 4, 20);

        List<Float> vector = null;
        try {
            List<float[]> vectors = embeddingClient.embed(List.of(query));
            if (!vectors.isEmpty()) {
                float[] raw = vectors.get(0);
                vector = new ArrayList<>(raw.length);
                for (float value : raw) {
                    vector.add(value);
                }
            }
        } catch (Exception exception) {
            // Embedding 不可用时降级为纯 BM25，不影响已有文档检索。
            log.warn("query embedding unavailable, fallback to bm25 only");
        }

        KnowledgeSearchResult searchResult;
        try {
            searchResult = indexGateway.search(
                    new KnowledgeSearchQuery(query, vector, criteria, editionId,
                            resolveContestId(editionId), candidateK)
            );
        } catch (Exception exception) {
            log.warn("knowledge retrieval failed: {}", exception.getClass().getSimpleName());
            return KnowledgeRetrievalResult.empty("知识库检索暂不可用");
        }

        List<KnowledgeSearchHit> fused = fuse(searchResult.bm25Hits(), searchResult.vectorHits(), topK);
        if (fused.isEmpty()) {
            return KnowledgeRetrievalResult.empty("知识库中没有找到相关规则");
        }
        double coverage = keywordCoverage(query, fused);
        if (coverage < properties.getMinKeywordCoverage()) {
            return new KnowledgeRetrievalResult(List.of(), false, coverage, "检索证据不足");
        }
        List<RetrievedChunk> chunks = new ArrayList<>();
        int index = 1;
        for (KnowledgeSearchHit hit : fused) {
            chunks.add(new RetrievedChunk(
                    "c" + index++,
                    hit.chunkId(),
                    hit.title(),
                    hit.docVersion(),
                    hit.sectionPath(),
                    hit.pageNo(),
                    hit.content(),
                    hit.score(),
                    hit.effectiveFrom()
            ));
        }
        return new KnowledgeRetrievalResult(chunks, true, coverage, null);
    }

    /**
     * 解析当前届次所属竞赛，用于命中只带 contest_id、不带 edition_id 的 CONTEST 文档。
     */
    private Long resolveContestId(Long editionId) {
        if (editionId == null) {
            return null;
        }
        try {
            var edition = editionService.get(editionId);
            if (edition == null || edition.contestId() == null || edition.contestId().isBlank()) {
                return null;
            }
            return Long.valueOf(edition.contestId());
        } catch (Exception exception) {
            log.warn("resolve contestId failed for edition {}", editionId);
            return null;
        }
    }

    List<KnowledgeSearchHit> fuse(
            List<KnowledgeSearchHit> bm25Hits,
            List<KnowledgeSearchHit> vectorHits,
            int topK
    ) {
        Map<String, Double> scores = new LinkedHashMap<>();
        Map<String, KnowledgeSearchHit> hits = new LinkedHashMap<>();
        accumulate(bm25Hits, scores, hits);
        accumulate(vectorHits, scores, hits);
        return scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .limit(topK)
                .map(entry -> {
                    KnowledgeSearchHit hit = hits.get(entry.getKey());
                    return new KnowledgeSearchHit(
                            hit.chunkId(),
                            hit.docId(),
                            hit.docVersion(),
                            hit.chunkNo(),
                            hit.title(),
                            hit.sectionPath(),
                            hit.pageNo(),
                            hit.content(),
                            entry.getValue(),
                            hit.effectiveFrom()
                    );
                })
                .toList();
    }

    private void accumulate(
            List<KnowledgeSearchHit> source,
            Map<String, Double> scores,
            Map<String, KnowledgeSearchHit> hits
    ) {
        if (source == null) {
            return;
        }
        int rank = 1;
        for (KnowledgeSearchHit hit : source) {
            scores.merge(hit.chunkId(), 1.0 / (RRF_K + rank), Double::sum);
            hits.putIfAbsent(hit.chunkId(), hit);
            rank++;
        }
    }

    double keywordCoverage(String query, List<KnowledgeSearchHit> hits) {
        Set<String> terms = termsOf(query);
        if (terms.isEmpty()) {
            return 1d;
        }
        StringBuilder corpus = new StringBuilder();
        for (KnowledgeSearchHit hit : hits) {
            corpus.append(hit.title() == null ? "" : hit.title())
                    .append(' ')
                    .append(hit.sectionPath() == null ? "" : hit.sectionPath())
                    .append(' ')
                    .append(hit.content() == null ? "" : hit.content())
                    .append('\n');
        }
        String normalized = corpus.toString().toLowerCase(Locale.ROOT);
        long matched = terms.stream().filter(normalized::contains).count();
        return (double) matched / terms.size();
    }

    private Set<String> termsOf(String query) {
        String normalized = query.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        Set<String> terms = new LinkedHashSet<>();
        for (String part : normalized.split(" ")) {
            String cleaned = part.replaceAll("[^a-z0-9\\u4e00-\\u9fa5]", "");
            if (cleaned.length() >= 2 && cleaned.matches("[a-z0-9]+")) {
                terms.add(cleaned);
            }
        }
        StringBuilder chinese = new StringBuilder();
        for (char ch : normalized.toCharArray()) {
            if (ch >= '\u4e00' && ch <= '\u9fa5') {
                chinese.append(ch);
            } else if (chinese.length() >= 2) {
                addBigrams(terms, chinese.toString());
                chinese.setLength(0);
            } else {
                chinese.setLength(0);
            }
        }
        if (chinese.length() >= 2) {
            addBigrams(terms, chinese.toString());
        }
        terms.removeAll(QUESTION_BIGRAMS);
        return terms;
    }

    private void addBigrams(Set<String> terms, String text) {
        if (text.length() == 1) {
            return;
        }
        for (int index = 0; index < text.length() - 1; index++) {
            terms.add(text.substring(index, index + 2));
        }
    }
}

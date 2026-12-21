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

    /** RRF 平滑常数，取经验值 60，用于削弱头部名次的绝对优势。 */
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

    /** ES 知识库索引网关，执行 BM25 与向量双路召回。 */
    private final KnowledgeIndexGateway indexGateway;
    /** 向量化客户端，用于把用户问题转换为查询向量。 */
    private final EmbeddingClient embeddingClient;
    /** 竞赛授权服务，提供当前用户的范围访问条件。 */
    private final ContestAuthorizationService contestAuthorizationService;
    /** 届次服务，用于根据届次 ID 反查所属竞赛 ID。 */
    private final EditionService editionService;
    /** AI 模块配置，提供 topK、最低关键词覆盖率等检索参数。 */
    private final AiProperties properties;

    /**
     * 执行知识库混合检索并判断证据是否充分。
     *
     * <p>步骤：空问题直接返回空结果 → 读取当前用户访问条件 → 生成查询向量（失败降级为纯 BM25）
     * → 调索引网关执行 BM25 + kNN 召回 → RRF 融合取 topK → 计算关键词覆盖率 →
     * 覆盖率低于阈值时判定证据不足。Embedding 或检索异常都返回空结果而不是向上抛出。</p>
     *
     * @param query     用户问题
     * @param editionId 当前届次上下文，可为 null
     * @return 带引用编号的片段列表与证据充分性判断
     */
    public KnowledgeRetrievalResult retrieve(String query, Long editionId) {
        // 问题为空或全是空白时无法检索，直接返回空结果并注明原因。
        if (query == null || query.isBlank()) {
            return KnowledgeRetrievalResult.empty("问题为空");
        }
        // 读取当前登录用户的竞赛访问条件（角色、学校、省份、授权范围等）。
        ContestAccessCriteria criteria = contestAuthorizationService.currentAccessCriteria();
        // topK 为最终保留条数，候选数按 topK 的 4 倍且至少 20 放大，为融合留出余量。
        int topK = Math.max(1, properties.getTopK());
        // 候选召回条数放大到 topK 的 4 倍且至少 20，保证融合前有足够候选。
        int candidateK = Math.max(topK * 4, 20);

        // 查询向量可为空：为空时索引网关只执行 BM25 检索。
        List<Float> vector = null;
        try {
            // 调用 Embedding 客户端，把用户问题转成查询向量。
            List<float[]> vectors = embeddingClient.embed(List.of(query));
            // 返回了向量时取第一条作为查询向量。
            if (!vectors.isEmpty()) {
                // 取出原始 float 数组形式的向量。
                float[] raw = vectors.get(0);
                // 创建 Float 列表承载查询向量，供 ES kNN 查询使用。
                vector = new ArrayList<>(raw.length);
                // 把原始 float 数组逐个装箱成 Float 加入列表。
                for (float value : raw) {
                    vector.add(value);
                }
            }
        } catch (Exception exception) {
            // Embedding 不可用时降级为纯 BM25，不影响已有文档检索。
            log.warn("query embedding unavailable, fallback to bm25 only");
        }

        // 声明检索结果变量，下面在 try 中调用索引网关赋值。
        KnowledgeSearchResult searchResult;
        try {
            // 调用索引网关执行 BM25 与可选 kNN 双路召回。
            // 参数依次为：问题原文、查询向量（null 时只做 BM25）、访问范围条件、
            // 当前届次（可为 null）、届次所属竞赛 ID（命中只带 contest_id 的文档）、每路候选条数。
            searchResult = indexGateway.search(
                    new KnowledgeSearchQuery(query, vector, criteria, editionId,
                            resolveContestId(editionId), candidateK)
            );
        } catch (Exception exception) {
            // 索引不可用或查询异常时按无结果处理，由上层决定拒答。
            log.warn("knowledge retrieval failed: {}", exception.getClass().getSimpleName());
            return KnowledgeRetrievalResult.empty("知识库检索暂不可用");
        }

        // 用 RRF 融合 BM25 与向量两路结果，只保留前 topK 条。
        List<KnowledgeSearchHit> fused = fuse(searchResult.bm25Hits(), searchResult.vectorHits(), topK);
        // 融合后没有任何片段说明知识库里没有相关内容。
        if (fused.isEmpty()) {
            // 两路均无命中时直接返回证据不足。
            return KnowledgeRetrievalResult.empty("知识库中没有找到相关规则");
        }
        // 计算问题关键词在融合结果中的覆盖率，用来判断证据是否相关。
        double coverage = keywordCoverage(query, fused);
        // 覆盖率低于配置阈值时，认为命中片段与问题关联度不足。
        if (coverage < properties.getMinKeywordCoverage()) {
            // 覆盖率不足说明命中片段与问题关联度低，返回 sufficient=false 供上层拒答。
            return new KnowledgeRetrievalResult(List.of(), false, coverage, "检索证据不足");
        }
        // 创建最终返回的片段列表，每个片段带引用编号。
        List<RetrievedChunk> chunks = new ArrayList<>();
        // 引用编号从 1 开始，依次生成 c1、c2…
        int index = 1;
        // 为融合后的片段分配 c1、c2… 引用编号，供上层回答时回引。
        for (KnowledgeSearchHit hit : fused) {
            // 把命中对象转换成带引用编号的 RetrievedChunk。
            chunks.add(new RetrievedChunk(
                    // 引用编号，如 c1、c2。
                    "c" + index++,
                    // 切片 ID。
                    hit.chunkId(),
                    // 文档标题。
                    hit.title(),
                    // 文档版本号。
                    hit.docVersion(),
                    // 切片章节路径。
                    hit.sectionPath(),
                    // 页码，可能为 null。
                    hit.pageNo(),
                    // 切片正文。
                    hit.content(),
                    // 融合后的相关度分数。
                    hit.score(),
                    // 文档生效开始时间。
                    hit.effectiveFrom()
            ));
        }
        // 证据充分：返回片段列表、sufficient=true 和覆盖率，没有额外提示信息。
        return new KnowledgeRetrievalResult(chunks, true, coverage, null);
    }

    /**
     * 解析当前届次所属竞赛，用于命中只带 contest_id、不带 edition_id 的 CONTEST 文档。
     */
    private Long resolveContestId(Long editionId) {
        // 没有届次上下文时不需要解析竞赛 ID，直接返回 null。
        if (editionId == null) {
            return null;
        }
        try {
            // 按届次 ID 查询届次信息。
            var edition = editionService.get(editionId);
            // 届次不存在，或者届次没有有效的竞赛 ID 时返回 null。
            if (edition == null || edition.contestId() == null || edition.contestId().isBlank()) {
                return null;
            }
            // 把届次里的竞赛 ID 字符串解析成 Long 返回。
            return Long.valueOf(edition.contestId());
        } catch (Exception exception) {
            // 届次查询失败不影响检索，只是无法命中只带 contest_id 的 CONTEST 文档。
            log.warn("resolve contestId failed for edition {}", editionId);
            // 返回 null，表示本次无法按竞赛补充匹配。
            return null;
        }
    }

    /**
     * 使用 RRF（Reciprocal Rank Fusion）融合 BM25 与向量两路结果。
     *
     * <p>每个 chunk 的分数为两路中各自 1/(60+rank) 之和，按总分降序截取 topK；
     * 同一 chunk 在结果中只保留首次出现的元数据，分数替换为融合分数。</p>
     */
    List<KnowledgeSearchHit> fuse(
            List<KnowledgeSearchHit> bm25Hits,
            List<KnowledgeSearchHit> vectorHits,
            int topK
    ) {
        // 分数按 chunkId 累加，命中记录只保留首次出现的那条。
        Map<String, Double> scores = new LinkedHashMap<>();
        // 保存每个 chunkId 首次命中时的完整元数据，用于构造融合结果。
        Map<String, KnowledgeSearchHit> hits = new LinkedHashMap<>();
        // 先把 BM25 一路按名次累加到分数表。
        accumulate(bm25Hits, scores, hits);
        // 再把向量一路按名次累加到同一张分数表，同一 chunk 两路分数相加。
        accumulate(vectorHits, scores, hits);
        // 按融合分数降序取前 topK 条，并用融合分数替换原始相关度。
        return scores.entrySet().stream()
                // 按分数值倒序排序，分数越高排越前。
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                // 只保留前 topK 条。
                .limit(topK)
                // 把每个 chunkId 的分数与元数据重新组装成命中对象。
                .map(entry -> {
                    // 取出该 chunkId 首次命中时的原始记录。
                    KnowledgeSearchHit hit = hits.get(entry.getKey());
                    // 复制原命中元数据，只把 score 替换成 RRF 融合后的总分。
                    return new KnowledgeSearchHit(
                            // 切片 ID。
                            hit.chunkId(),
                            // 所属文档 ID。
                            hit.docId(),
                            // 文档版本号。
                            hit.docVersion(),
                            // 切片序号。
                            hit.chunkNo(),
                            // 文档标题。
                            hit.title(),
                            // 切片章节路径。
                            hit.sectionPath(),
                            // 页码。
                            hit.pageNo(),
                            // 切片正文。
                            hit.content(),
                            // 融合后的 RRF 总分。
                            entry.getValue(),
                            // 文档生效开始时间。
                            hit.effectiveFrom()
                    );
                })
                // 收集成不可变列表作为最终融合结果。
                .toList();
    }

    /**
     * 把一路召回结果按名次累加到 RRF 分数表，并记录首次命中的片段元数据。
     */
    private void accumulate(
            List<KnowledgeSearchHit> source,
            Map<String, Double> scores,
            Map<String, KnowledgeSearchHit> hits
    ) {
        // 这一路没有召回结果时直接返回，不参与融合。
        if (source == null) {
            return;
        }
        // 名次从 1 开始，1 表示该路召回的第一名。
        int rank = 1;
        // 按召回顺序遍历每一个命中片段。
        for (KnowledgeSearchHit hit : source) {
            // 名次越靠前贡献越大；同一 chunk 出现在两路时分数相加。
            scores.merge(hit.chunkId(), 1.0 / (RRF_K + rank), Double::sum);
            // 只记录该 chunkId 第一次出现时的元数据，后续命中不覆盖。
            hits.putIfAbsent(hit.chunkId(), hit);
            // 名次递增，下一个命中贡献更小的 RRF 分数。
            rank++;
        }
    }

    /**
     * 计算查询关键词在命中片段（标题、章节路径、正文）中的覆盖率。
     *
     * <p>查询无有效关键词时返回 1；覆盖率 = 命中关键词数 / 关键词总数。</p>
     */
    double keywordCoverage(String query, List<KnowledgeSearchHit> hits) {
        // 从问题中提取用于覆盖率判断的关键词集合。
        Set<String> terms = termsOf(query);
        // 没有有效关键词（例如全是疑问词）时无法判断覆盖率，直接按 1 处理。
        if (terms.isEmpty()) {
            return 1d;
        }
        // 拼接所有命中片段的文本作为匹配语料。
        StringBuilder corpus = new StringBuilder();
        // 遍历每条命中片段，把标题、章节路径、正文拼成语料。
        for (KnowledgeSearchHit hit : hits) {
            corpus.append(hit.title() == null ? "" : hit.title())
                    // 字段之间用空格分隔，避免词与词粘连。
                    .append(' ')
                    .append(hit.sectionPath() == null ? "" : hit.sectionPath())
                    .append(' ')
                    .append(hit.content() == null ? "" : hit.content())
                    // 每条片段结束后换行，保持语料可读。
                    .append('\n');
        }
        // 语料统一转小写，后面做不区分大小写的包含判断。
        String normalized = corpus.toString().toLowerCase(Locale.ROOT);
        // 统计在语料中出现过的关键词占比。
        long matched = terms.stream().filter(normalized::contains).count();
        // 覆盖率 = 命中关键词数 / 关键词总数。
        return (double) matched / terms.size();
    }

    /**
     * 从查询文本中提取用于覆盖率计算的关键词集合。
     *
     * <p>英文/数字按空白分词，长度至少 2；中文按连续汉字切分为二元组；
     * 最后剔除“在哪”“什么”等只承担提问结构的疑问/指代二元词。</p>
     */
    private Set<String> termsOf(String query) {
        // 查询转小写、把连续空白压缩成单个空格，再去掉首尾空白。
        String normalized = query.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        // 用有序去重集合保存提取出的关键词，保证顺序稳定。
        Set<String> terms = new LinkedHashSet<>();
        // 英文与数字词：清洗标点后保留长度不小于 2 的纯字母数字词。
        for (String part : normalized.split(" ")) {
            // 去掉标点等非字母、非数字、非汉字的字符。
            String cleaned = part.replaceAll("[^a-z0-9\\u4e00-\\u9fa5]", "");
            // 清洗后长度至少 2 且全部由字母数字组成，才作为英文/数字关键词。
            if (cleaned.length() >= 2 && cleaned.matches("[a-z0-9]+")) {
                terms.add(cleaned);
            }
        }
        // 中文连续片段切分为二元组，单个汉字不计入。
        StringBuilder chinese = new StringBuilder();
        // 逐个字符扫描，把连续汉字攒成一个片段。
        for (char ch : normalized.toCharArray()) {
            // 当前字符是汉字时，追加到中文片段缓冲区。
            if (ch >= '\u4e00' && ch <= '\u9fa5') {
                chinese.append(ch);
            } else if (chinese.length() >= 2) {
                // 遇到非汉字且片段至少 2 个字时，切成二元组并清空缓冲区。
                addBigrams(terms, chinese.toString());
                chinese.setLength(0);
            } else {
                // 片段不足 2 个汉字无法组成二元组，直接丢弃并清空。
                chinese.setLength(0);
            }
        }
        // 扫描结束后如果缓冲区还剩至少 2 个汉字，同样切成二元组。
        if (chinese.length() >= 2) {
            addBigrams(terms, chinese.toString());
        }
        // 剔除不携带领域信息的疑问/指代二元词。
        terms.removeAll(QUESTION_BIGRAMS);
        // 返回最终的关键词集合。
        return terms;
    }

    /** 把一段文本切分为相邻二元组加入集合；长度不足 2 时忽略。 */
    private void addBigrams(Set<String> terms, String text) {
        // 长度为 1 时无法组成二元组，直接返回。
        if (text.length() == 1) {
            return;
        }
        // 依次取相邻两个字符组成二元组。
        for (int index = 0; index < text.length() - 1; index++) {
            // 把从 index 开始的两个字符加入关键词集合。
            terms.add(text.substring(index, index + 2));
        }
    }
}

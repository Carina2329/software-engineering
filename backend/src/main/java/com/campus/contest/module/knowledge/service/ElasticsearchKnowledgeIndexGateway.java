package com.campus.contest.module.knowledge.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchHit;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 基于 Elasticsearch 的知识库索引网关。
 *
 * <p>索引写入使用幂等 _id，校验同时检查 _bulk 每个 item 的 errors 与 _id 集合差集；
 * 检索使用知识库独立的五种 scope 过滤（GLOBAL/PROVINCE/CONTEST/EDITION/SCHOOL），
 * 不复用竞赛搜索的文档可见性字段，避免两套语义互相污染。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ElasticsearchKnowledgeIndexGateway implements KnowledgeIndexGateway {

    /** ES 客户端，用于执行索引管理、批量写入与检索请求。 */
    private final ElasticsearchClient elasticsearchClient;
    /** AI 模块配置，提供知识库物理索引名前缀与 live 别名。 */
    private final AiProperties properties;

    /**
     * 为指定文档重建 staging 索引并返回索引名。
     *
     * <p>staging 索引名由 {@link #stagingIndexName(String)} 推导，每次入库都是全量重建：
     * 同名索引已存在时先删除，再按 classpath 下的 {@code ai/kb-index-mapping.json} 创建映射。</p>
     */
    @Override
    public String createStagingIndex(String docKey) {
        // 根据文档键推导出本次要创建的 staging 索引名。
        String index = stagingIndexName(docKey);
        try {
            // 先向 ES 查询这个 staging 索引是否已经存在。
            boolean exists = elasticsearchClient.indices()
                    .exists(request -> request.index(index))
                    .value();
            // 已存在同名索引时，需要先清理再重建。
            if (exists) {
                // 同名 staging 可能是上次失败残留，先删除再重建，避免旧 chunk 混入。
                elasticsearchClient.indices().delete(request -> request.index(index));
            }
            // 从 classpath 读取索引映射 JSON，并关闭输入流和字符流。
            try (var input = new ClassPathResource("ai/kb-index-mapping.json").getInputStream();
                 Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                // 按映射文件创建全新的 staging 索引，字段定义和分词配置来自 JSON。
                elasticsearchClient.indices().create(request -> request
                        .index(index)
                        .withJson(reader));
            }
            // 返回创建好的 staging 索引名，供后续写入和切换别名使用。
            return index;
        } catch (IOException exception) {
            // ES 通信或映射文件读取失败时，统一转换为 AI 服务不可用异常。
            throw unavailable(exception);
        }
    }

    /**
     * 由文档键推导 staging 索引名：{@code <knowledgeIndex>_staging_<安全化 docKey>}。
     *
     * <p>非法字符替换为下划线，避免 ES 索引命名限制导致创建失败。</p>
     */
    @Override
    public String stagingIndexName(String docKey) {
        // docKey 为空时使用 unknown，其余仅保留字母、数字、下划线和连字符。
        String safe = docKey == null ? "unknown" : docKey.replaceAll("[^a-zA-Z0-9_-]", "_");
        // 拼出“知识库索引前缀 + _staging_ + 安全化文档键”的完整索引名。
        return properties.getKnowledgeIndex() + "_staging_" + safe;
    }

    /**
     * 从当前 live 别名复制其他文档到 staging，并排除正在发布的新版本文档。
     *
     * <p>复制目的是让切换别名后之前已发布的文档继续可检索；排除 doc_id 是为了避免把
     * 同一文档的旧版本 chunk 复制进新索引。当前没有 live 索引时直接返回。</p>
     */
    @Override
    public void copyFromAlias(String stagingIndex, String excludeDocId) {
        // 查询 live 别名当前指向的物理索引，用来判断线上是否已有可复制的文档。
        String currentIndex = currentAliasIndex();
        // 没有已发布的 live 索引时无需复制。
        if (currentIndex == null) {
            return;
        }
        try {
            // 使用 reindex 从别名读取，并排除本文档旧版本；refresh=true 让复制结果立即可见。
            var response = elasticsearchClient.reindex(request -> request
                    // 复制来源：当前 live 别名下的所有已发布 chunk。
                    .source(source -> source
                            // 通过别名读取，别名背后就是当前线上索引。
                            .index(properties.getKnowledgeAlias())
                            // 排除 doc_id 等于当前文档 ID 的旧 chunk，避免旧版本被复制进新索引。
                            .query(query -> query.bool(bool -> bool
                                    .mustNot(mustNot -> mustNot.term(term -> term
                                            .field("doc_id")
                                            .value(FieldValue.of(excludeDocId)))))))
                    // 复制目标是本次新建的 staging 索引。
                    .dest(dest -> dest.index(stagingIndex))
                    // 复制完成后立即刷新，让文档马上可被检索。
                    .refresh(true));
            // reindex 只要存在失败项就视为失败，避免不完整快照被切换上线。
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 既有文档复制失败");
            }
        } catch (IOException exception) {
            // ES 通信失败时转换为统一的 AI 服务不可用异常。
            throw unavailable(exception);
        }
    }

    /**
     * 向指定索引批量写入 chunk 文档，以 chunkId 作为 {@code _id} 保证幂等覆盖。
     *
     * <p>空集合直接返回成功；写入后强制 refresh，并逐个 item 检查 error 收集失败 chunkId。</p>
     */
    @Override
    public BulkIndexResult bulkIndex(String index, List<KnowledgeIndexDocument> documents) {
        // 没有文档需要写入时，直接返回“成功、0 条、无失败”的结果，不访问 ES。
        if (documents == null || documents.isEmpty()) {
            return new BulkIndexResult(true, 0, List.of());
        }
        try {
            // 创建批量请求构造器，逐个追加写入操作。
            BulkRequest.Builder builder = new BulkRequest.Builder();
            // 遍历每个待写入的 chunk 文档。
            for (KnowledgeIndexDocument document : documents) {
                // 以 chunkId 作为 _id，同一版本重复写入会覆盖而不是新增。
                builder.operations(operation -> operation.index(indexBuilder -> indexBuilder
                        .index(index)
                        .id(document.chunkId())
                        .document(document)));
            }
            // 入库后立即做 _id 差集校验，必须强制刷新，避免 ES 近实时刷新窗口误判缺失。
            builder.refresh(Refresh.True);
            // 执行 bulk 请求，拿到每个 item 的执行结果。
            BulkResponse response = elasticsearchClient.bulk(builder.build());
            // 收集写入失败的 chunkId，供调用方只重试失败项。
            List<String> failedIds = new ArrayList<>();
            // 收集 item 级错误，由调用方对失败 chunk 重试。
            for (BulkResponseItem item : response.items()) {
                // 该 item 带有 error 说明这条文档写入失败。
                if (item.error() != null) {
                    // 记录失败文档的 _id，也就是 chunkId。
                    failedIds.add(item.id());
                }
            }
            // 无失败项即成功；总条数取实际处理的 item 数，并带回失败 ID 列表。
            return new BulkIndexResult(failedIds.isEmpty(), response.items().size(), failedIds);
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 用 ids 查询校验索引中实际存在的文档与期望 chunkId 集合的差集。
     *
     * <p>不取 _source 以减小响应体；期望集合为空时直接返回两个空集合。</p>
     */
    @Override
    public IndexVerifyResult verifyIds(String index, Collection<String> expectedIds) {
        // 把期望 ID 放进有序去重集合，保持稳定顺序并方便做差集运算。
        Set<String> expected = new LinkedHashSet<>(expectedIds);
        // 期望集合为空说明没有需要校验的文档，直接返回空的缺失和多余集合。
        if (expected.isEmpty()) {
            return new IndexVerifyResult(Set.of(), Set.of());
        }
        try {
            // 按 _id 精确匹配期望集合，fetch(false) 不返回 _source。
            SearchResponse<Void> response = elasticsearchClient.search(
                    request -> request
                            // 校验的目标索引。
                            .index(index)
                            // 取足够的返回条数（至少 10，且比期望数多留 20 条余量）。
                            .size(Math.max(10, expected.size() + 20))
                            // 用 ids 查询只取 _id 在期望集合里的文档。
                            .query(query -> query.ids(ids -> ids.values(new ArrayList<>(expected))))
                            // 不拉取文档内容，减小响应体。
                            .source(source -> source.fetch(false)),
                    Void.class
            );
            // 记录 ES 实际返回存在的文档 ID。
            Set<String> found = new HashSet<>();
            // 遍历每个命中结果，取出它的 _id。
            for (Hit<Void> hit : response.hits().hits()) {
                // 把命中的 _id 加入已存在集合。
                found.add(hit.id());
            }
            // 分别计算期望集合中缺失的 ID 与索引中多出的 ID。
            Set<String> missing = new LinkedHashSet<>(expected);
            // 从期望集合中移除实际存在的，剩下的就是缺失 ID。
            missing.removeAll(found);
            Set<String> extra = new LinkedHashSet<>(found);
            // 从实际存在集合中移除期望的，剩下的就是多余脏数据 ID。
            extra.removeAll(expected);
            // 返回缺失与多余两组 ID，供调用方判断写入是否一致。
            return new IndexVerifyResult(missing, extra);
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 按 doc_id 删除指定文档的全部 chunk，用于清理旧版本或失败版本。
     *
     * <p>refresh=true 使删除立即可见；存在失败项时抛异常。</p>
     */
    @Override
    public void deleteByDocIds(String index, Collection<String> docIds) {
        // 没有要删除的文档 ID 时直接跳过，不发起 ES 请求。
        if (docIds == null || docIds.isEmpty()) {
            return;
        }
        try {
            // 按 doc_id 精确删除，docIds 为空时已提前跳过。
            var response = elasticsearchClient.deleteByQuery(request -> request
                    // 删除操作作用在指定索引上。
                    .index(index)
                    // 删除后立即刷新，让旧 chunk 马上不可检索。
                    .refresh(true)
                    // 查询条件：doc_id 命中待删除文档 ID 集合的所有 chunk。
                    .query(query -> query.terms(term -> term
                            .field("doc_id")
                            .terms(terms -> terms.value(
                                    // 把字符串 docId 列表转换成 ES 需要的 FieldValue 列表。
                                    docIds.stream().map(FieldValue::of).toList())))));
            // delete_by_query 可能部分失败，存在失败项即抛出。
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 旧版本 chunk 删除失败");
            }
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 按 {@code _id} 批量删除指定 chunk，用于入库失败后的清理。
     *
     * <p>幂等操作：不存在的 {@code _id} 删除不会报错；chunkIds 为空时跳过。</p>
     */
    @Override
    public void deleteByChunkIds(String index, Collection<String> chunkIds) {
        // 没有要清理的 chunkId 时直接跳过，不发起 ES 请求。
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        try {
            // 创建批量请求构造器，用批量 delete 一次性清理多个 chunk。
            BulkRequest.Builder builder = new BulkRequest.Builder();
            // 逐条构造 delete 操作，并强制刷新使清理立即生效。
            for (String chunkId : chunkIds) {
                // 在指定索引下按 _id（即 chunkId）追加一条删除操作。
                builder.operations(operation -> operation.delete(delete -> delete
                        .index(index)
                        .id(chunkId)));
            }
            // 要求批量删除完成后立即刷新，让清理结果马上生效。
            builder.refresh(Refresh.True);
            // 执行批量删除请求；不存在的 _id 不会报错，操作天然幂等。
            elasticsearchClient.bulk(builder.build());
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 原子地把 live 别名切换到目标索引。
     *
     * <p>同一次 update_aliases 中先移除所有索引上的同名别名，再挂到目标索引，
     * 保证别名始终只指向一个物理索引。</p>
     */
    @Override
    public void switchAliasTo(String index) {
        try {
            // 先移除所有索引上的旧别名，再添加到新索引，两步在同一请求内原子执行。
            var remove = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    // 移除动作：在所有索引（*）上摘掉知识库 live 别名。
                    action.remove(rem -> rem.index("*").alias(properties.getKnowledgeAlias())));
            var add = co.elastic.clients.elasticsearch.indices.update_aliases.Action.of(action ->
                    // 添加动作：把知识库 live 别名挂到目标物理索引上。
                    action.add(added -> added.index(index)
                            .alias(properties.getKnowledgeAlias())));
            // 在一次 update_aliases 请求中同时提交移除和添加，保证别名切换原子生效。
            elasticsearchClient.indices().updateAliases(request -> request.actions(remove, add));
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 查询 live 别名当前指向的物理索引名。
     *
     * <p>别名不存在、未指向任何索引或查询异常时统一返回 null。</p>
     */
    @Override
    public String currentAliasIndex() {
        try {
            // 向 ES 查询知识库 live 别名当前挂载在哪些索引上。
            var response = elasticsearchClient.indices()
                    .getAlias(request -> request.name(properties.getKnowledgeAlias()));
            // getAlias 可能返回多个索引，取第一个即可；异常按无别名处理。
            return response.result().keySet().stream().findFirst().orElse(null);
        } catch (Exception exception) {
            // 别名不存在或查询出错时返回 null，调用方据此认为当前没有线上索引。
            return null;
        }
    }

    /**
     * 删除指定物理索引；索引名为空时跳过，索引不存在时由 ignoreUnavailable 忽略。
     */
    @Override
    public void deleteIndex(String index) {
        // 索引名为空或全是空白时没有可删除目标，直接返回。
        if (index == null || index.isBlank()) {
            return;
        }
        try {
            // ignoreUnavailable=true 使索引不存在时不报错，便于重复清理。
            elasticsearchClient.indices().delete(request -> request
                    // 指定要删除的物理索引名。
                    .index(index)
                    // 索引不存在时忽略错误，让清理操作可以安全重试。
                    .ignoreUnavailable(true));
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 把指定文档在索引内的所有 chunk 状态更新为 PUBLISHED。
     */
    @Override
    public void markPublished(String index, Collection<String> docIds) {
        // 复用状态更新逻辑，把指定文档的所有 chunk 状态改为 PUBLISHED。
        updateStatus(index, docIds, "PUBLISHED");
    }

    /**
     * 把指定文档在索引内的所有 chunk 状态更新为 ARCHIVED，使其立即退出检索。
     */
    @Override
    public void markArchived(String index, Collection<String> docIds) {
        // 复用状态更新逻辑，把指定文档的所有 chunk 状态改为 ARCHIVED。
        updateStatus(index, docIds, "ARCHIVED");
    }

    /**
     * 按 doc_id 批量更新索引内文档的 status 字段。
     *
     * <p>使用 update_by_query 并强制 refresh；存在失败项时抛异常。</p>
     */
    private void updateStatus(String index, Collection<String> docIds, String status) {
        // 没有目标文档 ID 时直接跳过，不发起 ES 请求。
        if (docIds == null || docIds.isEmpty()) {
            return;
        }
        try {
            // 按 doc_id 批量匹配并更新状态字段，refresh=true 使状态立即生效。
            var response = elasticsearchClient.updateByQuery(request -> request
                    // 更新操作作用在指定索引上。
                    .index(index)
                    // 更新后立即刷新，使状态变化马上反映到检索结果。
                    .refresh(true)
                    // 查询条件：doc_id 命中待更新文档 ID 集合的所有 chunk。
                    .query(query -> query.terms(term -> term
                            .field("doc_id")
                            .terms(terms -> terms.value(
                                    // 把字符串 docId 列表转换成 ES 需要的 FieldValue 列表。
                                    docIds.stream().map(FieldValue::of).toList()))))
                    // 用内联脚本把命中文档的 _source.status 改成目标状态。
                    .script(script -> script.inline(inline -> inline
                            .source("ctx._source.status = '" + status + "'"))));
            // update_by_query 存在失败项时抛异常，避免调用方误以为状态已全部更新。
            if (response.failures() != null && !response.failures().isEmpty()) {
                throw new IllegalStateException("ES 文档状态更新失败: " + status);
            }
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 通过 live 别名执行 BM25 与可选 kNN 双路检索。
     *
     * <p>BM25 使用 title^3、section_path^2、content 的 multi_match，并叠加统一的
     * 安全与生效过滤；向量检索仅在提供非空 queryVector 时执行，使用相同过滤条件。
     * 两路结果分别返回，由调用方融合。</p>
     */
    @Override
    public KnowledgeSearchResult search(KnowledgeSearchQuery query) {
        // 空查询直接返回空结果，不访问 ES。
        if (query.query() == null || query.query().isBlank()) {
            return KnowledgeSearchResult.empty();
        }
        try {
            // 统一过滤条件：范围可见性 + PUBLISHED 状态 + 生效时间区间 + 可选届次上下文。
            List<Query> filters = buildFilters(query);
            // BM25 文本检索：标题权重最高，其次章节路径，最后正文。
            Query textQuery = Query.of(q -> q.bool(bool -> bool
                    // 先挂上前面组装好的安全、状态、时间和届次过滤条件。
                    .filter(filters)
                    // must 子句要求文档至少匹配一个检索词，并按字段权重打分。
                    .must(must -> must.multiMatch(multi -> multi
                            .query(query.query())
                            // title 权重 3 倍、section_path 权重 2 倍、content 权重 1 倍。
                            .fields("title^3", "section_path^2", "content")
                            // BestFields 表示取命中最优字段的分数作为文档得分。
                            .type(co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType.BestFields)))));
            // 在 live 别名上执行 BM25 检索，取前 topK 条并反序列化为索引文档。
            SearchResponse<KnowledgeIndexDocument> bm25Response = elasticsearchClient.search(
                    request -> request
                            // 通过别名查询，只命中当前已发布的线上索引。
                            .index(properties.getKnowledgeAlias())
                            // 限制返回条数为调用方要求的 topK。
                            .size(query.topK())
                            // 使用上面构造的 BM25 查询。
                            .query(textQuery),
                    KnowledgeIndexDocument.class
            );
            // 把 BM25 的 ES 命中结果转换成统一的检索命中对象。
            List<KnowledgeSearchHit> bm25Hits = toHits(bm25Response);

            // 向量检索结果默认为空列表；没有查询向量时就保持为空。
            List<KnowledgeSearchHit> vectorHits = List.of();
            // 仅当调用方提供查询向量时执行 kNN 检索。
            if (query.queryVector() != null && !query.queryVector().isEmpty()) {
                // 在 live 别名上执行 kNN 向量检索，同样取前 topK 条。
                SearchResponse<KnowledgeIndexDocument> vectorResponse = elasticsearchClient.search(
                        request -> request
                                // 仍然只查询线上别名指向的索引。
                                .index(properties.getKnowledgeAlias())
                                // 返回条数与 BM25 保持一致，便于两路融合。
                                .size(query.topK())
                                // 把过滤条件同时放进普通 query，保证 kNN 候选也受安全约束。
                                .query(q -> q.bool(bool -> bool.filter(filters)))
                                // kNN 近邻检索配置。
                                .knn(knn -> knn
                                        // 使用切片正文的向量字段做相似度检索。
                                        .field("content_vector")
                                        // 传入用户问题向量。
                                        .queryVector(query.queryVector())
                                        // numCandidates 取 topK 的 4 倍且至少 20，提高召回候选数。
                                        .k((long) query.topK())
                                        .numCandidates(Math.max(query.topK() * 4L, 20L))
                                        // kNN 候选同样应用范围与状态过滤。
                                        .filter(filters)),
                        KnowledgeIndexDocument.class
                );
                // 把向量检索的 ES 命中结果转换成统一的检索命中对象。
                vectorHits = toHits(vectorResponse);
            }
            // 两路命中分别保留原始评分，由检索服务做 RRF 融合。
            return new KnowledgeSearchResult(bm25Hits, vectorHits);
        } catch (IOException exception) {
            // ES 通信异常统一转换为 AI 服务不可用。
            throw unavailable(exception);
        }
    }

    /**
     * 探测 live 别名是否存在；ES 异常时按不可用处理。
     */
    @Override
    public boolean available() {
        try {
            // 别名存在即视为知识库检索可用。
            return elasticsearchClient.indices()
                    .exists(request -> request.index(properties.getKnowledgeAlias()))
                    .value();
        } catch (Exception exception) {
            // ES 连不上或探测报错时，一律认为知识库检索不可用。
            return false;
        }
    }

    /**
     * 知识库最终过滤：范围可见性（OR）与届次上下文（AND）同时生效。
     *
     * <p>五种 scope 的规则：</p>
     * <ul>
     *   <li>GLOBAL：scope_type=GLOBAL 且 visibility=PUBLIC，所有登录用户可见；</li>
     *   <li>PROVINCE：scope_type=PROVINCE 且 province_code 命中本人省份（管理员为授权省份集合）；</li>
     *   <li>SCHOOL：scope_type=SCHOOL 且 school_id 命中本人学校；</li>
     *   <li>CONTEST：管理员按 owner_org_id 授权；普通用户在届次上下文内按 edition_id 命中；</li>
     *   <li>EDITION：管理员按 edition_id 授权；普通用户在届次上下文内按当前 edition_id 命中。</li>
     * </ul>
     *
     * <p>带届次上下文时再 AND 一个条件：只保留该届次文档或与届次无关的文档，
     * 避免其他届次的 EDITION/CONTEST 文档混入结果。</p>
     */
    List<Query> buildFilters(KnowledgeSearchQuery query) {
        // 准备一个过滤条件列表，后续所有条件之间都是 AND 关系。
        List<Query> filters = new ArrayList<>();
        // 加入范围可见性过滤，决定当前用户能看到哪些范围的文档。
        filters.add(scopeVisibilityQuery(query));
        // 只有已发布文档可被检索；入库中（READY/EMBEDDED/PUBLISHING）一律不可见。
        filters.add(term("status", "PUBLISHED"));
        // 取 Asia/Shanghai 当前时间并转成 ISO 字符串，作为生效/失效时间的比较基准。
        String now = java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
        // 加入生效开始时间过滤：未设置或已经开始生效的文档才保留。
        filters.add(effectiveFromQuery(now));
        // 加入生效结束时间过滤：未设置或尚未过期的文档才保留。
        filters.add(effectiveToQuery(now));
        // 查询带了届次上下文时，再限制只保留该届次或与届次无关的文档。
        if (query.editionId() != null) {
            filters.add(editionContextQuery(query.editionId()));
        }
        // 返回组装好的全部过滤条件。
        return filters;
    }

    /** 生效时间：未设置视为立即生效，设置后必须不晚于当前时间。 */
    private Query effectiveFromQuery(String now) {
        // 构造 bool 查询，下面两个 should 条件满足任意一个即可。
        return Query.of(q -> q.bool(bool -> bool
                // 条件一：文档没有 effective_from 字段，视为不限制开始时间、立即生效。
                .should(inner -> inner.bool(missing -> missing
                        .mustNot(mustNot -> mustNot.exists(exists -> exists.field("effective_from")))))
                // 条件二：effective_from 字段存在且小于等于当前时间，说明已经生效。
                .should(inner -> inner.range(range -> range
                        .field("effective_from")
                        .lte(co.elastic.clients.json.JsonData.of(now))))
                // 至少满足一个 should 条件。
                .minimumShouldMatch("1")));
    }

    /** 失效时间：未设置视为长期有效，设置后必须不早于当前时间。 */
    private Query effectiveToQuery(String now) {
        // 构造 bool 查询，下面两个 should 条件满足任意一个即可。
        return Query.of(q -> q.bool(bool -> bool
                // 条件一：文档没有 effective_to 字段，视为长期有效、不设失效时间。
                .should(inner -> inner.bool(missing -> missing
                        .mustNot(mustNot -> mustNot.exists(exists -> exists.field("effective_to")))))
                // 条件二：effective_to 字段存在且大于等于当前时间，说明还没过期。
                .should(inner -> inner.range(range -> range
                        .field("effective_to")
                        .gte(co.elastic.clients.json.JsonData.of(now))))
                // 至少满足一个 should 条件。
                .minimumShouldMatch("1")));
    }

    /**
     * 构造范围可见性过滤：各范围子句之间为 OR 关系，命中任一可见子句即可。
     *
     * <p>全局管理员（manager 且 global）不受限制；其他管理员按授权组织、省份、事件和学校
     * 匹配 CONTEST/PROVINCE/EDITION/SCHOOL 文档；普通用户按本人学校、省份及当前届次上下文匹配；
     * GLOBAL 公开文档对所有登录用户开放。</p>
     */
    private Query scopeVisibilityQuery(KnowledgeSearchQuery query) {
        // 取出当前用户的访问条件，包含是否管理员、授权组织/省份/届次以及本人学校省份。
        ContestAccessCriteria criteria = query.criteria();
        // 全局管理员可查看全部范围文档。
        if (criteria != null && criteria.isManager() && criteria.isGlobal()) {
            // 返回 match_all，相当于不附加任何范围限制。
            return Query.of(q -> q.matchAll(matchAll -> matchAll));
        }
        // 收集多个“可见范围子句”，最终按 OR 关系合并。
        List<Query> clauses = new ArrayList<>();
        // GLOBAL 规则对所有登录用户开放，但必须是 PUBLIC。
        clauses.add(Query.of(q -> q.bool(bool -> bool
                // 文档范围类型必须是 GLOBAL。
                .filter(term("scope_type", "GLOBAL"))
                // 文档可见性必须是 PUBLIC，非公开的全局文档不放开。
                .filter(term("visibility", "PUBLIC")))));
        // 管理员按授权范围放开更多文档。
        if (criteria != null && criteria.isManager()) {
            // 有授权组织时，允许命中主办组织属于这些组织的 CONTEST 文档。
            if (!criteria.getOrganizationIds().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "CONTEST"))
                        .filter(terms("owner_org_id", stringValues(criteria.getOrganizationIds()))))));
            }
            // 有授权省份时，允许命中省份在这些省份内的 PROVINCE 文档。
            if (!criteria.getProvinceCodes().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "PROVINCE"))
                        .filter(terms("province_code", stringValues(criteria.getProvinceCodes()))))));
            }
            // 有授权届次时，允许命中 edition_id 在这些届次内的 EDITION 文档。
            if (!criteria.getEventIds().isEmpty()) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "EDITION"))
                        .filter(terms("edition_id", stringValues(criteria.getEventIds()))))));
            }
            // 学校管理员同样需要按本校 school_id 命中 SCHOOL 文档。
            if (criteria.getViewerSchoolId() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "SCHOOL"))
                        .filter(term("school_id", String.valueOf(criteria.getViewerSchoolId()))))));
            }
            // 把管理员的所有可见子句用 OR 合并后返回。
            return anyOf(clauses);
        }
        // 普通用户：仅本人学校与省份的 SCHOOL/PROVINCE 文档。
        if (criteria != null) {
            // 用户归属了学校时，允许命中本校的 SCHOOL 文档。
            if (criteria.getViewerSchoolId() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "SCHOOL"))
                        .filter(term("school_id", String.valueOf(criteria.getViewerSchoolId()))))));
            }
            // 用户归属了省份时，允许命中本省的 PROVINCE 文档。
            if (criteria.getViewerProvinceCode() != null) {
                clauses.add(Query.of(q -> q.bool(bool -> bool
                        .filter(term("scope_type", "PROVINCE"))
                        .filter(term("province_code", String.valueOf(criteria.getViewerProvinceCode()))))));
            }
        }
        // 届次上下文内补充 CONTEST 与 EDITION 两类文档。
        if (query.editionId() != null) {
            // CONTEST 文档可能只带 contest_id、不带 edition_id，需按当前届次所属竞赛命中。
            List<Query> contestClauses = new ArrayList<>();
            // 允许 edition_id 直接等于当前届次的 CONTEST 文档。
            contestClauses.add(term("edition_id", String.valueOf(query.editionId())));
            // 如果已经解析出当前届次所属竞赛，也允许按 contest_id 命中。
            if (query.contestId() != null) {
                contestClauses.add(term("contest_id", String.valueOf(query.contestId())));
            }
            // 把 CONTEST 的两类命中条件用 OR 组合，作为一条可见子句加入。
            clauses.add(Query.of(q -> q.bool(bool -> bool
                    .filter(term("scope_type", "CONTEST"))
                    .filter(anyOf(contestClauses)))));
            // 允许查看 edition_id 等于当前届次的 EDITION 文档。
            clauses.add(Query.of(q -> q.bool(bool -> bool
                    .filter(term("scope_type", "EDITION"))
                    .filter(term("edition_id", String.valueOf(query.editionId()))))));
        }
        // 所有可见子句用 OR 合并，命中任意一条即表示该文档对当前用户可见。
        return anyOf(clauses);
    }

    /** 届次上下文：该届次文档，或与届次无关（edition_id 不存在）的文档。 */
    private Query editionContextQuery(Long editionId) {
        // 同届次文档，或未绑定届次（缺少 edition_id）的通用文档。
        Query sameEdition = Query.of(q -> q.term(term -> term
                .field("edition_id")
                .value(FieldValue.of(String.valueOf(editionId)))));
        // 构造“不存在 edition_id 字段”的条件，用来命中与届次无关的通用文档。
        Query editionAgnostic = Query.of(q -> q.bool(bool -> bool
                .mustNot(mustNot -> mustNot.exists(exists -> exists.field("edition_id")))));
        // 两类文档满足其一即可：属于当前届次，或者本身不带届次。
        return anyOf(List.of(sameEdition, editionAgnostic));
    }

    /** 将 Long 集合转为字符串列表，供 terms 查询使用。 */
    private List<String> stringValues(List<Long> values) {
        // 把每个 Long 值转成字符串，ES 索引里的对应字段以字符串形式存储。
        return values.stream().map(String::valueOf).toList();
    }

    /** 构造 minimum_should_match=1 的 should 查询，表示命中任一子句即可。 */
    private Query anyOf(List<Query> clauses) {
        // 把子句列表放进 should，并设置至少命中一个子句。
        return Query.of(q -> q.bool(bool -> bool
                .should(clauses)
                .minimumShouldMatch("1")));
    }

    /** 构造 terms 查询。 */
    private Query terms(String field, List<String> values) {
        // 对指定字段构造多值精确匹配查询，字段值命中列表中的任意一个即可。
        return Query.of(q -> q.terms(term -> term
                .field(field)
                // 把字符串值列表包装成 ES 的 FieldValue 列表。
                .terms(termValues -> termValues.value(
                        values.stream().map(FieldValue::of).toList()))));
    }

    /** 构造 term 查询。 */
    private Query term(String field, String value) {
        // 对指定字段构造单值精确匹配查询。
        return Query.of(q -> q.term(term -> term
                .field(field)
                .value(FieldValue.of(value))));
    }

    /**
     * 把 ES 检索响应转换为知识库检索命中列表，跳过无 _source 的文档。
     *
     * <p>doc_id 字符串解析失败时 docId 为 null；缺失评分按 0 处理。</p>
     */
    private List<KnowledgeSearchHit> toHits(SearchResponse<KnowledgeIndexDocument> response) {
        // 准备承载转换结果的命中列表。
        List<KnowledgeSearchHit> hits = new ArrayList<>();
        // 响应里没有任何命中结构时直接返回空列表，避免后续空指针。
        if (response.hits() == null || response.hits().hits() == null) {
            return hits;
        }
        // 逐个遍历 ES 返回的命中条目。
        for (Hit<KnowledgeIndexDocument> hit : response.hits().hits()) {
            // 取出命中条目反序列化后的文档内容，可能为 null。
            KnowledgeIndexDocument document = hit.source();
            // 没有 _source 内容的命中无法拼出业务字段，直接跳过。
            if (document == null) {
                continue;
            }
            // 把 ES 命中字段映射成业务层的 KnowledgeSearchHit 对象。
            hits.add(new KnowledgeSearchHit(
                    // ES 文档 _id，即 chunkId。
                    hit.id(),
                    // doc_id 字符串转回 Long，解析失败时为 null。
                    parseLong(document.docId()),
                    // 所属文档版本号。
                    document.docVersion(),
                    // 切片序号。
                    document.chunkNo(),
                    // 文档标题。
                    document.title(),
                    // 切片章节路径。
                    document.sectionPath(),
                    // 页码，MD/TXT 切片通常为 null。
                    document.pageNo(),
                    // 切片正文。
                    document.content(),
                    // 命中评分，缺失时按 0 分处理。
                    hit.score() == null ? 0d : hit.score(),
                    // 文档生效开始时间。
                    document.effectiveFrom()
            ));
        }
        // 返回全部转换后的命中结果。
        return hits;
    }

    /** 字符串转 Long，空值或非法格式返回 null。 */
    private static Long parseLong(String value) {
        try {
            // 原值为 null 时直接返回 null，否则尝试解析成 Long。
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException exception) {
            // 不是合法数字时返回 null，不影响其他字段的命中展示。
            return null;
        }
    }

    /**
     * 将 ES IO/查询异常转换为统一的 AI 服务不可用错误。
     *
     * <p>只在服务端日志记录异常类型，不向前端暴露 ES 地址、状态码或堆栈细节。</p>
     */
    private static BizException unavailable(Throwable cause) {
        // 只在服务端日志记录异常类型，不输出 ES 地址或堆栈细节。
        log.warn("AI knowledge ES operation failed: {}", cause.getClass().getSimpleName());
        // 构造统一的 AI 服务不可用业务异常返回给上层。
        return new BizException(
                ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                "知识库检索服务暂不可用"
        );
    }
}

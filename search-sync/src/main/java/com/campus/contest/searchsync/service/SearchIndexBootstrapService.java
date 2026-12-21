package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.db.ContestSearchSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.elasticsearch.SearchIndexClient;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.model.ContestSearchRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Supplier;

public final class SearchIndexBootstrapService {

    /** 日志中输出每批导入数量、索引切换等关键阶段，便于审计和排障。 */
    private static final Logger LOG = LoggerFactory.getLogger(
            SearchIndexBootstrapService.class
    );
    /** 物理索引前缀；后面拼 UTC 时间和随机后缀，避免同名冲突并保留版本语义。 */
    private static final String PHYSICAL_INDEX_PREFIX = "contest_search_v1_";
    /** UTC 时间格式，保证不同时区机器生成的索引名排序一致。 */
    private static final DateTimeFormatter INDEX_TIME = DateTimeFormatter
            .ofPattern("yyyyMMddHHmmssSSS")
            .withZone(ZoneOffset.UTC);

    /** MySQL 只读数据源，负责 count 和 keyset 分页。 */
    private final ContestSearchSource source;
    /** ES 索引生命周期客户端，负责建/写/刷/数/切别名/删。 */
    private final SearchIndexClient client;
    /** MySQL 行到 ES 文档的映射器。 */
    private final ContestDocumentMapper mapper;
    /** 可注入时钟，用于生成索引名和测试时间。 */
    private final Clock clock;
    /** 随机后缀生成器，生产用 8 位随机十六进制，测试可固定。 */
    private final Supplier<String> suffixSupplier;
    /** 业务查询使用的稳定别名，例如 contest_search_live。 */
    private final String alias;
    /** 全量 bulk 每批条数。 */
    private final int batchSize;
    /** 切换别名后是否保留旧索引；false 时成功后删除旧索引。 */
    private final boolean keepOldIndices;

    public SearchIndexBootstrapService(
            ContestSearchSource source,
            SearchIndexClient client,
            ContestDocumentMapper mapper,
            Clock clock,
            Supplier<String> suffixSupplier,
            String alias,
            int batchSize,
            boolean keepOldIndices
    ) {
        this.source = source;
        this.client = client;
        this.mapper = mapper;
        this.clock = clock;
        this.suffixSupplier = suffixSupplier;
        this.alias = alias;
        this.batchSize = batchSize;
        this.keepOldIndices = keepOldIndices;
    }

    /**
     * 不连接 Canal 的一次性全量重建。
     * 它会先 stage，再确认 MySQL 数量在导入前后稳定且与 ES 一致，最后切 alias。
     */
    public BootstrapResult rebuild() {
        StagedBootstrap staged = stage();
        try {
            long sourceCountAfter = source.count();
            if (staged.sourceCountBefore() != sourceCountAfter
                    || sourceCountAfter != staged.elasticsearchCount()) {
                throw new IllegalStateException(
                        "MySQL changed or count mismatch: before=" + staged.sourceCountBefore()
                                + ", after=" + sourceCountAfter
                                + ", elasticsearch=" + staged.elasticsearchCount()
                                + ". Re-run the full rebuild against a stable data set."
                );
            }
            return activate(staged, sourceCountAfter);
        } catch (RuntimeException exception) {
            cleanupFailedIndex(staged.physicalIndex(), exception);
            throw exception;
        }
    }

    /** 自动分配新的物理索引名并执行暂存导入。 */
    public StagedBootstrap stage() {
        return stage(allocatePhysicalIndex());
    }

    /**
     * 生成类似 contest_search_v1_时间_随机后缀 的物理索引名。
     * 随机后缀避免同一毫秒并发重建时发生名称冲突。
     */
    public String allocatePhysicalIndex() {
        return nextPhysicalIndex();
    }

    /**
     * 在指定物理索引中完成全量导入，但不切换 alias。
     *
     * <p>此阶段业务查询仍然访问旧 alias；新索引处于“暂存”状态，失败时可安全删除。</p>
     */
    public StagedBootstrap stage(String physicalIndex) {
        if (!client.ping()) {
            throw new IllegalStateException("Elasticsearch is not reachable");
        }

        long sourceCountBefore = source.count();
        List<String> oldIndices = client.resolveAlias(alias);
        try {
            client.createIndex(physicalIndex, MappingDefinition.load());
            LoadStats stats = loadDocuments(physicalIndex);
            client.refresh(physicalIndex);

            long sourceCountAfter = source.count();
            long elasticsearchCount = client.count(physicalIndex);
            if (stats.documentCount != elasticsearchCount) {
                throw new IllegalStateException(
                        "Indexed document count mismatch: loaded=" + stats.documentCount
                                + ", elasticsearch=" + elasticsearchCount
                );
            }
            return new StagedBootstrap(
                    physicalIndex,
                    alias,
                    sourceCountBefore,
                    sourceCountAfter,
                    elasticsearchCount,
                    stats.batchCount,
                    oldIndices
            );
        } catch (RuntimeException exception) {
            cleanupFailedIndex(physicalIndex, exception);
            throw exception;
        }
    }

    /**
     * 激活暂存索引。
     *
     * <p>先再次 refresh 和比较最终 MySQL/ES 数量，再切 alias；只有 alias 切换成功
     * 才删除旧索引。切 alias 失败会清理新索引，不破坏旧查询入口。</p>
     */
    public BootstrapResult activate(StagedBootstrap staged, long finalMysqlCount) {
        if (!staged.alias().equals(alias)) {
            throw new IllegalArgumentException("Staged bootstrap alias does not match this service");
        }
        client.refresh(staged.physicalIndex());
        long elasticsearchCount = client.count(staged.physicalIndex());
        if (finalMysqlCount != elasticsearchCount) {
            throw new IllegalStateException(
                    "Final convergence check failed: mysql=" + finalMysqlCount
                            + ", elasticsearch=" + elasticsearchCount
            );
        }
        try {
            client.switchAlias(alias, staged.physicalIndex(), staged.previousIndices());
        } catch (RuntimeException exception) {
            cleanupFailedIndex(staged.physicalIndex(), exception);
            throw exception;
        }
        deletePreviousIndices(staged.previousIndices(), staged.physicalIndex());
        return new BootstrapResult(
                staged.physicalIndex(),
                alias,
                finalMysqlCount,
                elasticsearchCount,
                staged.batchCount(),
                staged.previousIndices()
        );
    }

    /**
     * keyset 分批读取 MySQL 并 bulk 写入 ES。
     * lastEditionId 只取上一批最后一条，保证下一页严格向后推进。
     */
    private LoadStats loadDocuments(String physicalIndex) {
        long lastEditionId = 0L;
        long documentCount = 0L;
        int batchCount = 0;
        while (true) {
            List<ContestSearchRow> rows = source.fetchAfter(lastEditionId, batchSize);
            if (rows.isEmpty()) {
                break;
            }
            List<ContestSearchDocument> documents = rows.stream()
                    .map(mapper::map)
                    .toList();
            client.bulkIndex(physicalIndex, documents);
            documentCount += documents.size();
            batchCount++;
            lastEditionId = rows.get(rows.size() - 1).editionId();
            LOG.info(
                    "Indexed batch {}: {} documents, lastEditionId={}",
                    batchCount,
                    documents.size(),
                    lastEditionId
            );
        }
        return new LoadStats(documentCount, batchCount);
    }

    /** 将 UTC 时间格式化并清洗随机后缀，生成合法 ES 索引名。 */
    private String nextPhysicalIndex() {
        Instant now = clock.instant();
        String suffix = suffixSupplier.get();
        if (suffix == null || suffix.isBlank()) {
            throw new IllegalStateException("Physical index suffix must not be blank");
        }
        String normalized = suffix.toLowerCase().replaceAll("[^a-z0-9]", "");
        return PHYSICAL_INDEX_PREFIX + INDEX_TIME.format(now) + "_" + normalized;
    }

    /**
     * alias 切换成功后按配置决定是否删除旧索引。
     * 删除失败只记 warning，因为新索引已经可查询，旧索引残留不会影响正确性。
     */
    private void deletePreviousIndices(List<String> oldIndices, String newIndex) {
        if (keepOldIndices) {
            LOG.info("Keeping previous indices: {}", oldIndices);
            return;
        }
        for (String oldIndex : oldIndices) {
            if (oldIndex.equals(newIndex)) {
                continue;
            }
            try {
                client.deleteIndex(oldIndex);
                LOG.info("Deleted previous index {}", oldIndex);
            } catch (RuntimeException exception) {
                LOG.warn("Alias switched, but failed to delete previous index {}", oldIndex, exception);
            }
        }
    }

    /** 暂存失败时尽力删除不完整索引，不掩盖原始异常。 */
    private void cleanupFailedIndex(String physicalIndex, RuntimeException original) {
        try {
            if (client.indexExists(physicalIndex)) {
                client.deleteIndex(physicalIndex);
            }
        } catch (RuntimeException cleanupFailure) {
            original.addSuppressed(cleanupFailure);
        }
    }

    /** 全量导入统计：从 MySQL 读出了多少文档、实际 bulk 了多少批。 */
    private record LoadStats(long documentCount, int batchCount) {
    }
}

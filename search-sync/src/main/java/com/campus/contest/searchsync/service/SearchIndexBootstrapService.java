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

    private static final Logger LOG = LoggerFactory.getLogger(
            SearchIndexBootstrapService.class
    );
    private static final String PHYSICAL_INDEX_PREFIX = "contest_search_v1_";
    private static final DateTimeFormatter INDEX_TIME = DateTimeFormatter
            .ofPattern("yyyyMMddHHmmssSSS")
            .withZone(ZoneOffset.UTC);

    private final ContestSearchSource source;
    private final SearchIndexClient client;
    private final ContestDocumentMapper mapper;
    private final Clock clock;
    private final Supplier<String> suffixSupplier;
    private final String alias;
    private final int batchSize;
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

    private record LoadStats(long documentCount, int batchCount) {
    }
}

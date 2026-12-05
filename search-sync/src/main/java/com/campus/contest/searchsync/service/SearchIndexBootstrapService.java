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

    public StagedBootstrap stage() {
        return stage(allocatePhysicalIndex());
    }

    public String allocatePhysicalIndex() {
        return nextPhysicalIndex();
    }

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

    private String nextPhysicalIndex() {
        Instant now = clock.instant();
        String suffix = suffixSupplier.get();
        if (suffix == null || suffix.isBlank()) {
            throw new IllegalStateException("Physical index suffix must not be blank");
        }
        String normalized = suffix.toLowerCase().replaceAll("[^a-z0-9]", "");
        return PHYSICAL_INDEX_PREFIX + INDEX_TIME.format(now) + "_" + normalized;
    }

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

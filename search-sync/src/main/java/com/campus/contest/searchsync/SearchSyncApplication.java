package com.campus.contest.searchsync;

import com.campus.contest.searchsync.canal.CanalBatch;
import com.campus.contest.searchsync.canal.CanalConnectorEventReader;
import com.campus.contest.searchsync.canal.CanalEventReader;
import com.campus.contest.searchsync.config.SyncSettings;
import com.campus.contest.searchsync.db.JdbcContestSearchSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.elasticsearch.HttpSearchIndexClient;
import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.campus.contest.searchsync.service.BootstrapResult;
import com.campus.contest.searchsync.service.CanalDocumentPlanner;
import com.campus.contest.searchsync.service.CanalIncrementalSyncService;
import com.campus.contest.searchsync.service.SearchIndexBootstrapService;
import com.campus.contest.searchsync.service.StagedBootstrap;
import com.campus.contest.searchsync.state.AtomicJsonSyncStateStore;
import com.campus.contest.searchsync.state.BinlogPosition;
import com.campus.contest.searchsync.state.BinlogPositionReader;
import com.campus.contest.searchsync.state.JdbcBinlogPositionReader;
import com.campus.contest.searchsync.state.SyncCheckpoint;
import com.campus.contest.searchsync.state.SyncStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public final class SearchSyncApplication {

    private static final Logger LOG = LoggerFactory.getLogger(SearchSyncApplication.class);

    private SearchSyncApplication() {
    }

    public static void main(String[] args) throws Exception {
        SyncSettings settings;
        try {
            settings = SyncSettings.fromEnvironment(args);
        } catch (SyncSettings.HelpRequestedException exception) {
            printUsage();
            return;
        }

        Clock clock = Clock.systemUTC();
        HttpSearchIndexClient client = new HttpSearchIndexClient(settings);
        JdbcContestSearchSource source = new JdbcContestSearchSource(settings);
        ContestDocumentMapper mapper = new ContestDocumentMapper();
        SearchIndexBootstrapService bootstrapService = new SearchIndexBootstrapService(
                source,
                client,
                mapper,
                clock,
                () -> UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                settings.getAlias(),
                settings.getBatchSize(),
                settings.isKeepOldIndices()
        );

        switch (settings.getMode()) {
            case BOOTSTRAP -> runBootstrap(bootstrapService, client);
            case INCREMENTAL -> runIncremental(settings, source, mapper, client, clock);
            case BOOTSTRAP_THEN_INCREMENTAL ->
                    runBootstrapThenIncremental(
                            settings,
                            source,
                            mapper,
                            client,
                            bootstrapService,
                            clock
                    );
        }
    }

    private static void runBootstrap(
            SearchIndexBootstrapService service,
            HttpSearchIndexClient client
    ) {
        if (!client.ping()) {
            throw new IllegalStateException("Elasticsearch is not reachable");
        }
        printResult(service.rebuild());
    }

    private static void runIncremental(
            SyncSettings settings,
            JdbcContestSearchSource source,
            ContestDocumentMapper mapper,
            HttpSearchIndexClient client,
            Clock clock
    ) throws InterruptedException {
        SyncStateStore stateStore = stateStore(settings);
        SyncCheckpoint stored = stateStore.load().orElseThrow(() -> new IllegalStateException(
                "Incremental checkpoint is missing; run bootstrap-then-incremental first."
        ));
        if ("FULL_LOADING".equals(stored.phase())) {
            throw new IllegalStateException(
                    "The previous bootstrap did not reach READY; rerun bootstrap-then-incremental."
            );
        }
        if (!client.ping()) {
            throw new IllegalStateException("Elasticsearch is not reachable");
        }
        if (!client.indexExists(stored.physicalIndex())) {
            throw new IllegalStateException(
                    "Checkpoint index does not exist: " + stored.physicalIndex()
            );
        }
        BinlogPositionReader positionReader = new JdbcBinlogPositionReader(settings);
        positionReader.requireAvailable(stored.position());

        CanalIncrementalSyncService service = incrementalService(
                settings,
                source,
                mapper,
                client,
                clock,
                stateStore,
                new CanalConnectorEventReader(settings.getCanal()),
                stored.physicalIndex()
        );
        try {
            service.restore();
            service.connect();
            runLiveLoop(service, settings.getCanal().idleExitCount());
        } finally {
            service.close();
        }
    }

    private static void runBootstrapThenIncremental(
            SyncSettings settings,
            JdbcContestSearchSource source,
            ContestDocumentMapper mapper,
            HttpSearchIndexClient client,
            SearchIndexBootstrapService bootstrapService,
            Clock clock
    ) throws InterruptedException {
        if (!client.ping()) {
            throw new IllegalStateException("Elasticsearch is not reachable");
        }
        CanalEventReader reader = new CanalConnectorEventReader(settings.getCanal());
        SyncStateStore stateStore = stateStore(settings);
        reader.connect();
        CanalIncrementalSyncService incrementalService = null;
        try {
            /*
             * Opening the subscription before the full scan anchors Canal's replay
             * window. The first batch remains unacknowledged until the staged index
             * has been populated, so changes during the full scan remain replayable.
             */
            Optional<CanalBatch> prefetched = reader.getWithoutAck(
                    settings.getCanal().idleTimeout()
            );
            BinlogPositionReader positionReader = new JdbcBinlogPositionReader(settings);
            BinlogPosition start = positionReader.current();
            positionReader.requireAvailable(start);
            String physicalIndex = bootstrapService.allocatePhysicalIndex();

            incrementalService = incrementalService(
                    settings,
                    source,
                    mapper,
                    client,
                    clock,
                    stateStore,
                    reader,
                    physicalIndex
            );
            incrementalService.initializeNew(start);
            LOG.info(
                    "Recorded binlog checkpoint before full load: file={}, position={}, "
                            + "targetIndex={}, destination={}",
                    start.file(),
                    start.position(),
                    physicalIndex,
                    settings.getCanal().destination()
            );

            StagedBootstrap staged = bootstrapService.stage(physicalIndex);
            LOG.info(
                    "Staged full load completed: index={}, mysqlBefore={}, mysqlAfter={}, es={}",
                    staged.physicalIndex(),
                    staged.sourceCountBefore(),
                    staged.sourceCountAfterLoad(),
                    staged.elasticsearchCount()
            );

            processUntilConverged(
                    incrementalService,
                    source,
                    client,
                    staged.physicalIndex(),
                    prefetched
            );
            BootstrapResult result = bootstrapService.activate(staged, source.count());
            incrementalService.markReady();
            printResult(result);
            runLiveLoop(incrementalService, settings.getCanal().idleExitCount());
        } finally {
            if (incrementalService != null) {
                incrementalService.close();
            } else {
                reader.close();
            }
        }
    }

    private static CanalIncrementalSyncService incrementalService(
            SyncSettings settings,
            JdbcContestSearchSource source,
            ContestDocumentMapper mapper,
            HttpSearchIndexClient client,
            Clock clock,
            SyncStateStore stateStore,
            CanalEventReader reader,
            String physicalIndex
    ) {
        return new CanalIncrementalSyncService(
                settings.getCanal().destination(),
                physicalIndex,
                settings.getAlias(),
                settings.getCanal().idleTimeout(),
                settings.getCanal().maxRetries(),
                settings.getCanal().retryBackoff(),
                reader,
                new CanalDocumentPlanner(source, mapper),
                client,
                stateStore,
                clock
        );
    }

    private static void processUntilConverged(
            CanalIncrementalSyncService service,
            JdbcContestSearchSource source,
            HttpSearchIndexClient client,
            String physicalIndex,
            Optional<CanalBatch> initialBatch
    ) {
        Optional<CanalBatch> next = initialBatch;
        int consecutiveEmptyPolls = 0;
        while (consecutiveEmptyPolls < 2) {
            if (next.isPresent()) {
                service.process(next.get());
                consecutiveEmptyPolls = 0;
            } else {
                consecutiveEmptyPolls++;
            }
            if (consecutiveEmptyPolls >= 2) {
                client.refresh(physicalIndex);
                long mysqlCount = source.count();
                long elasticsearchCount = client.count(physicalIndex);
                if (mysqlCount == elasticsearchCount) {
                    LOG.info(
                            "Full and incremental streams converged: mysql={}, elasticsearch={}",
                            mysqlCount,
                            elasticsearchCount
                    );
                    return;
                }
                consecutiveEmptyPolls = 0;
            }
            next = service.getWithoutAck();
        }
    }

    private static void runLiveLoop(
            CanalIncrementalSyncService service,
            int idleExitCount
    ) throws InterruptedException {
        int idlePolls = 0;
        while (!Thread.currentThread().isInterrupted()) {
            Optional<CanalBatch> batch = service.getWithoutAck();
            if (batch.isPresent()) {
                service.process(batch.get());
                idlePolls = 0;
                continue;
            }
            idlePolls++;
            service.logStatus();
            if (idleExitCount > 0 && idlePolls >= idleExitCount) {
                LOG.info("Stopping incremental loop after {} idle polls", idlePolls);
                return;
            }
            Thread.sleep(Duration.ofMillis(200).toMillis());
        }
    }

    private static SyncStateStore stateStore(SyncSettings settings) {
        return new AtomicJsonSyncStateStore(settings.getCanal().checkpointFile());
    }

    private static void printResult(BootstrapResult result) {
        try {
            System.out.println(
                    JsonSupport.mapper()
                            .writerWithDefaultPrettyPrinter()
                            .writeValueAsString(result)
            );
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to print bootstrap result", exception);
        }
    }

    private static void printUsage() {
        System.out.println("""
                Full or incremental synchronization of the contest search index.

                Required environment:
                  MYSQL_URL
                  MYSQL_USERNAME
                  MYSQL_PASSWORD
                  SEARCH_ELASTICSEARCH_URIS

                Optional Elasticsearch environment:
                  SEARCH_CONTEST_ALIAS (default contest_search_live)
                  SEARCH_ES_CONNECT_TIMEOUT (example 3s)
                  SEARCH_ES_SOCKET_TIMEOUT (example 10s)
                  SEARCH_ES_USERNAME / SEARCH_ES_PASSWORD

                Canal environment:
                  SEARCH_CANAL_HOST (default 127.0.0.1)
                  SEARCH_CANAL_PORT (default 11111)
                  SEARCH_CANAL_DESTINATION (default example)
                  SEARCH_CANAL_USERNAME / SEARCH_CANAL_PASSWORD
                  SEARCH_CANAL_FILTER_REGEX
                  SEARCH_CANAL_BATCH_SIZE (default 100)
                  SEARCH_CANAL_IDLE_TIMEOUT (default 1s)
                  SEARCH_CANAL_MAX_RETRIES (default 3)
                  SEARCH_CANAL_RETRY_BACKOFF (default 1s)
                  SEARCH_CANAL_CHECKPOINT_FILE
                  SEARCH_CANAL_IDLE_EXIT_COUNT (0 keeps the process running)

                Arguments:
                  --mode=bootstrap|incremental|bootstrap-then-incremental
                  --batch-size=500
                  --keep-old-indices=true
                  --help
                """);
    }
}

package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.canal.CanalBatch;
import com.campus.contest.searchsync.canal.CanalEventReader;
import com.campus.contest.searchsync.canal.CanalMutation;
import com.campus.contest.searchsync.elasticsearch.MutableSearchIndexClient;
import com.campus.contest.searchsync.state.BinlogPosition;
import com.campus.contest.searchsync.state.SyncCheckpoint;
import com.campus.contest.searchsync.state.SyncStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public final class CanalIncrementalSyncService {

    private static final Logger LOG = LoggerFactory.getLogger(
            CanalIncrementalSyncService.class
    );

    private final String destination;
    private final String physicalIndex;
    private final String alias;
    private final Duration idleTimeout;
    private final int maxRetries;
    private final Duration retryBackoff;
    private final CanalEventReader reader;
    private final CanalDocumentPlanner planner;
    private final MutableSearchIndexClient client;
    private final SyncStateStore stateStore;
    private final Clock clock;
    private final Sleeper sleeper;
    private SyncCheckpoint checkpoint;

    public CanalIncrementalSyncService(
            String destination,
            String physicalIndex,
            String alias,
            Duration idleTimeout,
            int maxRetries,
            Duration retryBackoff,
            CanalEventReader reader,
            CanalDocumentPlanner planner,
            MutableSearchIndexClient client,
            SyncStateStore stateStore,
            Clock clock
    ) {
        this(
                destination,
                physicalIndex,
                alias,
                idleTimeout,
                maxRetries,
                retryBackoff,
                reader,
                planner,
                client,
                stateStore,
                clock,
                duration -> Thread.sleep(duration.toMillis())
        );
    }

    CanalIncrementalSyncService(
            String destination,
            String physicalIndex,
            String alias,
            Duration idleTimeout,
            int maxRetries,
            Duration retryBackoff,
            CanalEventReader reader,
            CanalDocumentPlanner planner,
            MutableSearchIndexClient client,
            SyncStateStore stateStore,
            Clock clock,
            Sleeper sleeper
    ) {
        this.destination = destination;
        this.physicalIndex = physicalIndex;
        this.alias = alias;
        this.idleTimeout = idleTimeout;
        this.maxRetries = maxRetries;
        this.retryBackoff = retryBackoff;
        this.reader = reader;
        this.planner = planner;
        this.client = client;
        this.stateStore = stateStore;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public void initializeNew(BinlogPosition position) {
        checkpoint = SyncCheckpoint.starting(
                destination,
                alias,
                physicalIndex,
                position,
                clock.instant()
        );
        stateStore.save(checkpoint);
    }

    public void restore() {
        SyncCheckpoint stored = stateStore.load().orElseThrow(() -> new IllegalStateException(
                "Incremental sync checkpoint is missing. Run bootstrap-then-incremental first."
        ));
        validateStored(stored);
        checkpoint = stored.withPhase("INCREMENTAL", clock.instant());
        stateStore.save(checkpoint);
    }

    public SyncCheckpoint checkpoint() {
        if (checkpoint == null) {
            throw new IllegalStateException("Incremental sync checkpoint is not initialized");
        }
        return checkpoint;
    }

    public void connect() {
        reader.connect();
        LOG.info(
                "Canal connected: destination={}, targetIndex={}, checkpoint={}:{}",
                destination,
                physicalIndex,
                checkpoint().binlogFile(),
                checkpoint().binlogPosition()
        );
    }

    public Optional<CanalBatch> getWithoutAck() {
        return reader.getWithoutAck(idleTimeout);
    }

    public ProcessOutcome process(CanalBatch batch) {
        try {
            for (CanalMutation mutation : batch.mutations()) {
                executeWithRetry(mutation);
            }
            reader.acknowledge(batch.batchId());
            logStatus();
            return new ProcessOutcome(batch.mutations().size(), checkpoint.position());
        } catch (RuntimeException exception) {
            checkpoint = checkpoint.eventFailed(
                    safeFailureMessage(exception),
                    clock.instant()
            );
            stateStore.save(checkpoint);
            try {
                reader.rollback(batch.batchId());
            } catch (RuntimeException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        }
    }

    public void markReady() {
        checkpoint = checkpoint.withPhase("READY", clock.instant());
        stateStore.save(checkpoint);
        logStatus();
    }

    public void close() {
        reader.close();
    }

    public long syncDelaySeconds() {
        Instant lastEventTime = checkpoint().lastEventTime();
        if (lastEventTime == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(lastEventTime, clock.instant()).toSeconds());
    }

    public void logStatus() {
        SyncCheckpoint state = checkpoint();
        LOG.info(
                "sync status connection={} destination={} checkpoint={}:{} "
                        + "lastEventTime={} success={} failure={} retry={} delaySeconds={}",
                reader.isConnected() ? "UP" : "DOWN",
                destination,
                state.binlogFile(),
                state.binlogPosition(),
                state.lastEventTime(),
                state.successCount(),
                state.failureCount(),
                state.retryCount(),
                syncDelaySeconds()
        );
    }

    private void executeWithRetry(CanalMutation mutation) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                apply(mutation);
                checkpoint = checkpoint.eventSucceeded(
                        mutation.eventId(),
                        new BinlogPosition(mutation.binlogFile(), mutation.binlogPosition()),
                        mutation.executeTime(),
                        clock.instant()
                );
                stateStore.save(checkpoint);
                return;
            } catch (RuntimeException exception) {
                lastFailure = exception;
                if (attempt == maxRetries) {
                    break;
                }
                checkpoint = checkpoint.retried(clock.instant());
                stateStore.save(checkpoint);
                LOG.warn(
                        "Canal event failed; retrying eventId={} table={} position={}:{} "
                                + "attempt={}/{} reason={}",
                        mutation.eventId(),
                        mutation.tableName(),
                        mutation.binlogFile(),
                        mutation.binlogPosition(),
                        attempt + 1,
                        maxRetries,
                        safeFailureMessage(exception)
                );
                sleepWithBackoff(attempt);
            }
        }
        throw new IllegalStateException(
                "Canal event failed after " + (maxRetries + 1) + " attempts: "
                        + mutation.eventId(),
                lastFailure
        );
    }

    private void apply(CanalMutation mutation) {
        for (DocumentChange change : planner.plan(mutation)) {
            if (change.isDelete()) {
                client.deleteDocument(physicalIndex, change.editionId());
            } else {
                client.upsertDocument(physicalIndex, change.document());
            }
        }
    }

    private void sleepWithBackoff(int attempt) {
        long multiplier = Math.min(1L << Math.min(attempt, 5), 32L);
        try {
            sleeper.sleep(retryBackoff.multipliedBy(multiplier));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting to retry Canal event",
                    exception
            );
        }
    }

    private void validateStored(SyncCheckpoint stored) {
        if (!destination.equals(stored.destination())) {
            throw new IllegalStateException(
                    "Checkpoint destination mismatch: expected=" + destination
                            + ", actual=" + stored.destination()
            );
        }
        if (!physicalIndex.equals(stored.physicalIndex())) {
            throw new IllegalStateException(
                    "Checkpoint index mismatch: expected=" + physicalIndex
                            + ", actual=" + stored.physicalIndex()
            );
        }
        if (!alias.equals(stored.targetAlias())) {
            throw new IllegalStateException(
                    "Checkpoint alias mismatch: expected=" + alias
                            + ", actual=" + stored.targetAlias()
            );
        }
    }

    private String safeFailureMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getSimpleName();
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }

    public record ProcessOutcome(int processedMutations, BinlogPosition position) {
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }
}

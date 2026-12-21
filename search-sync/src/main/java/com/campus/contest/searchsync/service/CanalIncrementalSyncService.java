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

    /** 记录增量同步状态、重试、回滚和异常日志的记录器。 */
    private static final Logger LOG = LoggerFactory.getLogger(
            CanalIncrementalSyncService.class
    );

    /** Canal destination，用于 checkpoint 校验和状态日志。 */
    private final String destination;
    /** 当前要写入的版本化物理索引名；增量始终写 checkpoint 记录的这个索引。 */
    private final String physicalIndex;
    /** 业务查询别名；用于校验 checkpoint 是否属于当前目标。 */
    private final String alias;
    /** 单次拉取 Canal 的空闲等待时间。 */
    private final Duration idleTimeout;
    /** 单条事件失败后最多再重试多少次（总尝试次数为 maxRetries+1）。 */
    private final int maxRetries;
    /** 首次重试等待时间，后续按指数退避。 */
    private final Duration retryBackoff;
    /** Canal 事件读取接口，生产为 CanalConnectorEventReader，测试为内存实现。 */
    private final CanalEventReader reader;
    /** 把表变化规划成 edition 文档 upsert/delete 的规划器。 */
    private final CanalDocumentPlanner planner;
    /** 可写 ES 客户端，负责单文档 upsert/delete；_id 固定 edition_id。 */
    private final MutableSearchIndexClient client;
    /** checkpoint 持久化存储，生产是 AtomicJsonSyncStateStore。 */
    private final SyncStateStore stateStore;
    /** 可注入时钟，用于状态时间和测试。 */
    private final Clock clock;
    /** 可注入睡眠函数，测试中避免真的等待指数退避。 */
    private final Sleeper sleeper;
    /** 当前内存中的 checkpoint；任何成功/失败状态变化都会同步更新。 */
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

    /**
     * 新全量流程开始时写入 FULL_LOADING checkpoint。
     * 状态从此刻起记录 destination、alias 和物理索引，便于恢复时校验目标。
     */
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

    /**
     * 从磁盘加载 checkpoint 并切为 INCREMENTAL。
     * 缺 checkpoint、目标 destination/index/alias 不一致时直接失败。
     */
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

    /** 使用配置的 idleTimeout 向 Canal 要下一批未 ACK 事件。 */
    public Optional<CanalBatch> getWithoutAck() {
        return reader.getWithoutAck(idleTimeout);
    }

    /**
     * 处理一整批 Canal 事件。
     *
     * <p>只有全部 mutation 成功后才 ACK batchId。任一失败都会记录失败状态、
     * rollback 整批并抛出异常，使调用方停止循环，不能继续消费后续事件。</p>
     */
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

    /** 全量、补消费和 alias 切换都完成后，将 checkpoint 阶段设为 READY。 */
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

    /** 定期输出连接、destination、位点、最近事件时间和成功/失败计数。 */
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

    /**
     * 对有界重试的单事件执行。
     *
     * <p>每次尝试都重新执行 planner 和 MySQL 查询，因此重试时拿到的是数据库
     * 当前状态，而不是第一次事件里的旧列值。</p>
     */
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

    /**
     * 将一个业务事件展开成一组 ES 文档动作。
     * 删除和 upsert 都使用 edition_id，因此重放同一事件不会产生重复文档。
     */
    /**
     * 把一条 Canal 表变化展开为若干 ES 文档操作并逐个执行。
     *
     * <p>每个动作由规划器决定：有效届次 upsert，无效/删除届次 delete。因为 _id 固定
     * 为 edition_id，重复执行同一动作不会产生重复文档。</p>
     */
    private void apply(CanalMutation mutation) {
        for (DocumentChange change : planner.plan(mutation)) {
            if (change.isDelete()) {
                client.deleteDocument(physicalIndex, change.editionId());
            } else {
                client.upsertDocument(physicalIndex, change.document());
            }
        }
    }

    /** 指数退避，但最多倍增至 32 倍，避免无限等待。 */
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

    /** checkpoint 必须属于同一个 destination、alias 和物理索引才能恢复。 */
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

    /** 限制错误摘要长度，避免异常堆栈文本无限写入 checkpoint。 */
    private String safeFailureMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getSimpleName();
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }

    /**
     * 一批事件处理成功后的返回值。
     *
     * @param processedMutations 本批成功处理的 Canal 行事件数
     * @param position           本批完成后的最新成功 binlog 位点
     */
    public record ProcessOutcome(int processedMutations, BinlogPosition position) {
    }

    /** 抽象睡眠函数：生产执行 Thread.sleep，测试可记录退避时长但不真正阻塞。 */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }
}

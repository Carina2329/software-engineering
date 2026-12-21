package com.campus.contest.searchsync.state;

import java.time.Instant;

/**
 * 增量同步的持久化状态。
 *
 * <p>除 binlog 位点外还记录目标 alias、物理索引、处理计数和最近错误，
 * 便于确认 checkpoint 是否属于当前同步目标和判断恢复位置。</p>
 *
 * @param version          checkpoint JSON 结构版本，当前为 1
 * @param phase            FULL_LOADING / INCREMENTAL / READY
 * @param destination      Canal destination，恢复时必须与当前配置一致
 * @param targetAlias      目标业务别名，例如 contest_search_live
 * @param physicalIndex    本次同步的目标物理索引
 * @param binlogFile       最后成功处理事件所在 binlog 文件
 * @param binlogPosition   该文件中的字节偏移
 * @param lastEventId      最近成功处理的 Canal 事件标识
 * @param lastEventTime    最近事件在数据库执行的时间
 * @param lastProcessedAt  最近一次处理/状态更新时间
 * @param successCount     成功处理的事件数
 * @param failureCount     最终失败的事件数
 * @param retryCount       重试次数统计
 * @param lastFailure      最近失败原因摘要，最多 500 字符
 */
public record SyncCheckpoint(
        int version,
        String phase,
        String destination,
        String targetAlias,
        String physicalIndex,
        String binlogFile,
        long binlogPosition,
        String lastEventId,
        Instant lastEventTime,
        Instant lastProcessedAt,
        long successCount,
        long failureCount,
        long retryCount,
        String lastFailure
) {

    /** 当前 checkpoint JSON 版本；版本不匹配时拒绝加载，避免按错误结构恢复。 */
    public static final int CURRENT_VERSION = 1;

    /** 新建一次全量同步时的初始状态：阶段为 FULL_LOADING，位点为全量前记录的起点。 */
    public static SyncCheckpoint starting(
            String destination,
            String targetAlias,
            String physicalIndex,
            BinlogPosition position,
            Instant now
    ) {
        return new SyncCheckpoint(
                CURRENT_VERSION,
                "FULL_LOADING",
                destination,
                targetAlias,
                physicalIndex,
                position.file(),
                position.position(),
                null,
                null,
                now,
                0,
                0,
                0,
                null
        );
    }

    /** 把拆开的 file/position 重新组合成可比较位点。 */
    public BinlogPosition position() {
        return new BinlogPosition(binlogFile, binlogPosition);
    }

    /**
     * 事件成功后推进 checkpoint。
     *
     * <p>即使 Canal 重放旧事件，也不能把位点写回更早位置；这里比较新旧位点
     * 后只取更大者。</p>
     */
    public SyncCheckpoint eventSucceeded(
            String eventId,
            BinlogPosition position,
            Instant eventTime,
            Instant processedAt
    ) {
        BinlogPosition currentPosition = position();
        BinlogPosition nextPosition = position.compareTo(currentPosition) > 0
                ? position
                : currentPosition;
        return new SyncCheckpoint(
                CURRENT_VERSION,
                phase,
                destination,
                targetAlias,
                physicalIndex,
                nextPosition.file(),
                nextPosition.position(),
                eventId,
                eventTime,
                processedAt,
                successCount + 1,
                failureCount,
                retryCount,
                lastFailure
        );
    }

    /** 失败只增加失败计数和错误摘要，不推进 binlog 位点。 */
    public SyncCheckpoint eventFailed(String failure, Instant processedAt) {
        return new SyncCheckpoint(
                CURRENT_VERSION,
                phase,
                destination,
                targetAlias,
                physicalIndex,
                binlogFile,
                binlogPosition,
                lastEventId,
                lastEventTime,
                processedAt,
                successCount,
                failureCount + 1,
                retryCount,
                failure
        );
    }

    /** 单次重试增加 retryCount，但位点和成功/失败计数保持当前状态。 */
    public SyncCheckpoint retried(Instant processedAt) {
        return new SyncCheckpoint(
                CURRENT_VERSION,
                phase,
                destination,
                targetAlias,
                physicalIndex,
                binlogFile,
                binlogPosition,
                lastEventId,
                lastEventTime,
                processedAt,
                successCount,
                failureCount,
                retryCount + 1,
                lastFailure
        );
    }

    /** 切换阶段（FULL_LOADING、INCREMENTAL、READY）时保留全部同步进度。 */
    public SyncCheckpoint withPhase(String newPhase, Instant processedAt) {
        return new SyncCheckpoint(
                CURRENT_VERSION,
                newPhase,
                destination,
                targetAlias,
                physicalIndex,
                binlogFile,
                binlogPosition,
                lastEventId,
                lastEventTime,
                processedAt,
                successCount,
                failureCount,
                retryCount,
                lastFailure
        );
    }
}

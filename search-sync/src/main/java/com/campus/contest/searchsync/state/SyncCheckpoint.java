package com.campus.contest.searchsync.state;

import java.time.Instant;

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

    public static final int CURRENT_VERSION = 1;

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

    public BinlogPosition position() {
        return new BinlogPosition(binlogFile, binlogPosition);
    }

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

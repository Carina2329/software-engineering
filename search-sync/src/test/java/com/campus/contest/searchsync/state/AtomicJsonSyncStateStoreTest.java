package com.campus.contest.searchsync.state;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AtomicJsonSyncStateStoreTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void roundTripsCheckpointAndLeavesNoTemporaryFile() {
        Path stateFile = temporaryDirectory.resolve("checkpoints/search-sync-state.json");
        AtomicJsonSyncStateStore store = new AtomicJsonSyncStateStore(stateFile);
        SyncCheckpoint checkpoint = SyncCheckpoint.starting(
                "example",
                "contest_search_incremental_it",
                "contest_search_v1_20261205120000000_abcdef12",
                new BinlogPosition("mysql-bin.000123", 4567),
                Instant.parse("2026-12-05T04:00:00Z")
        ).eventSucceeded(
                "mysql-bin.000123:4567:contest:UPDATE:1001",
                new BinlogPosition("mysql-bin.000123", 4599),
                Instant.parse("2026-12-05T04:00:01Z"),
                Instant.parse("2026-12-05T04:00:02Z")
        );

        store.save(checkpoint);

        assertThat(store.load()).contains(checkpoint);
        assertThat(Files.exists(stateFile)).isTrue();
        assertThat(Files.exists(stateFile.resolveSibling(
                stateFile.getFileName() + ".tmp"
        ))).isFalse();
    }

    @Test
    void neverMovesCheckpointPositionBackwards() {
        SyncCheckpoint checkpoint = SyncCheckpoint.starting(
                "example",
                "alias",
                "index",
                new BinlogPosition("mysql-bin.000200", 5000),
                Instant.EPOCH
        );

        SyncCheckpoint updated = checkpoint.eventSucceeded(
                "older-event",
                new BinlogPosition("mysql-bin.000199", 9000),
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(1)
        );

        assertThat(updated.position()).isEqualTo(new BinlogPosition("mysql-bin.000200", 5000));
    }
}

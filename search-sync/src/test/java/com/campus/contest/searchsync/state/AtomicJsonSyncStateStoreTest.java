package com.campus.contest.searchsync.state;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 checkpoint 原子持久化和位点防倒退。
 *
 * <p>checkpoint 是重启恢复的依据，必须能完整读写且不留下临时文件；同时不能因
 * Canal 重放旧事件而把已成功位点往回调。</p>
 */
class AtomicJsonSyncStateStoreTest {

    /** JUnit 为每个测试创建独立临时目录，避免测试之间共享 checkpoint。 */
    @TempDir
    Path temporaryDirectory;

    /** 保存后读回内容相等，正式文件存在，.tmp 临时文件已被删除。 */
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

    /** 当前位点已是 000200:5000，再收到更早的 000199:9000 成功事件也不能回退。 */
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

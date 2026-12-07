package com.campus.contest.searchsync.state;

import java.util.Optional;

/**
 * checkpoint 持久化接口。
 * 实现必须避免半写 JSON，确保进程崩溃后能读取完整状态。
 */
public interface SyncStateStore {

    Optional<SyncCheckpoint> load();

    void save(SyncCheckpoint checkpoint);
}

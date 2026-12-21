package com.campus.contest.searchsync.state;

import java.util.Optional;

/**
 * checkpoint 持久化接口。
 * 实现必须避免半写 JSON，确保进程崩溃后能读取完整状态。
 */
public interface SyncStateStore {

    /** 读取上次保存的 checkpoint；文件不存在返回 empty，JSON/版本非法则抛异常。 */
    Optional<SyncCheckpoint> load();

    /** 原子保存 checkpoint；实现必须先写临时文件再替换，避免半截 JSON。 */
    void save(SyncCheckpoint checkpoint);
}

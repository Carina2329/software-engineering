package com.campus.contest.searchsync.state;

import java.util.Optional;

public interface SyncStateStore {

    Optional<SyncCheckpoint> load();

    void save(SyncCheckpoint checkpoint);
}

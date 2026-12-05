package com.campus.contest.searchsync.canal;

import java.time.Duration;
import java.util.Optional;

public interface CanalEventReader extends AutoCloseable {

    void connect();

    boolean isConnected();

    Optional<CanalBatch> getWithoutAck(Duration timeout);

    void acknowledge(long batchId);

    void rollback(long batchId);

    @Override
    void close();
}

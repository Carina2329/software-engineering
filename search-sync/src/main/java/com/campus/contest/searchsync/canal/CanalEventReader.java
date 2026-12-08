package com.campus.contest.searchsync.canal;

import java.time.Duration;
import java.util.Optional;

/**
 * Canal 消费边界。
 *
 * <p>getWithoutAck 取到事件后，调用方只有在 ES 和 checkpoint 都处理成功时
 * 才能 acknowledge；失败必须 rollback，保证 Canal Server 能重新投递。</p>
 */
public interface CanalEventReader extends AutoCloseable {

    /** 建立连接并订阅配置的库表正则。 */
    void connect();

    /** 判断连接是否仍然有效，用于状态日志。 */
    boolean isConnected();

    /** 在指定等待时间内取一批未 ACK 事件；没有事件时返回 empty。 */
    Optional<CanalBatch> getWithoutAck(Duration timeout);

    /** 整批成功后确认消费。 */
    void acknowledge(long batchId);

    /** 失败时回滚本批，不推进 Canal 消费位点。 */
    void rollback(long batchId);

    @Override
    void close();
}

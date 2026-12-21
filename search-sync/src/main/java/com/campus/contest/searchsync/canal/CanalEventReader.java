package com.campus.contest.searchsync.canal;

import java.time.Duration;
import java.util.Optional;

/**
 * Canal 消费边界接口，屏蔽底层 Canal Client 的连接、订阅、拉取和 ACK 细节。
 *
 * <p>这是同步链路与 Canal 之间的“接口隔离”：上层只依赖本接口，测试时可以替换成
 * 内存事件源，不需要真的启动 Canal Server。</p>
 *
 * <p>ACK 语义必须遵守：{@link #getWithoutAck(Duration)} 取到事件后，调用方只有在
 * ES 写入和 checkpoint 落盘都成功时才能 {@link #acknowledge(long)}；任一步失败必须
 * {@link #rollback(long)}，保证 Canal Server 能重新投递这一批，不静默丢事件。</p>
 */
public interface CanalEventReader extends AutoCloseable {

    /** 建立 Canal 连接并按配置的库表正则订阅；同一实例重复调用应保持幂等。 */
    void connect();

    /** 判断底层连接是否仍然有效，仅用于状态日志和监控，不改变消费状态。 */
    boolean isConnected();

    /**
     * 在指定等待时间内取一批未 ACK 事件。
     *
     * <p>返回的批次只是“租约”，此时位点尚未确认；没有事件时返回 empty。</p>
     */
    Optional<CanalBatch> getWithoutAck(Duration timeout);

    /** 整批所有事件都完成 ES 写入且 checkpoint 已落盘后，确认消费本批。 */
    void acknowledge(long batchId);

    /** 失败时回滚本批，不推进 Canal 消费位点，让后续重试可以重新收到同一批。 */
    void rollback(long batchId);

    /** 释放 Canal 连接；关闭失败不应覆盖业务主异常。 */
    @Override
    void close();
}

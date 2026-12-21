package com.campus.contest.searchsync.canal;

import java.util.List;

/**
 * 一次从 Canal Server 取回的原始消息批次，经过解析后的内部表示。
 *
 * <p>一次 {@code getWithoutAck} 可能返回多个 MySQL 表的行事件。Canal 的 ACK/rollback
 * 以整个 {@code batchId} 为单位，因此下游必须先把本对象里的所有 mutation 全部处理成功，
 * 才能 ACK；只要有一条失败，就要回滚整批，等待 Canal 重新投递。</p>
 *
 * @param batchId       Canal Server 的 ACK/rollback 标识
 * @param mutations     解析后的行事件
 * @param rawEntryCount 原始 Entry 数，包含被跳过的非 ROWDATA 项
 */
public record CanalBatch(long batchId, List<CanalMutation> mutations, int rawEntryCount) {

    public CanalBatch {
        // 冻结事件列表，防止调用方在重试或记录日志时意外修改本批事件内容。
        mutations = List.copyOf(mutations);
    }
}

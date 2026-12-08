package com.campus.contest.searchsync.canal;

import java.util.List;

/**
 * 一批 Canal 行变化。
 *
 * @param batchId       Canal Server 的 ACK/rollback 标识
 * @param mutations     解析后的行事件
 * @param rawEntryCount 原始 Entry 数，包含被跳过的非 ROWDATA 项
 */
public record CanalBatch(long batchId, List<CanalMutation> mutations, int rawEntryCount) {

    public CanalBatch {
        mutations = List.copyOf(mutations);
    }
}

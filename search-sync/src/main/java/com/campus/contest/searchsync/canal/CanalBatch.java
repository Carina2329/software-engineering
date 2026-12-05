package com.campus.contest.searchsync.canal;

import java.util.List;

public record CanalBatch(long batchId, List<CanalMutation> mutations, int rawEntryCount) {

    public CanalBatch {
        mutations = List.copyOf(mutations);
    }
}

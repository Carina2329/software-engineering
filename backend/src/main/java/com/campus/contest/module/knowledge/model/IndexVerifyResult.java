package com.campus.contest.module.knowledge.model;

import java.util.Set;

/**
 * ES 写入后的 _id 差集校验结果。
 *
 * @param missingIds 期望存在但索引中缺失的 chunkId
 * @param extraIds   索引中存在但不在期望集合中的 chunkId
 */
public record IndexVerifyResult(
        Set<String> missingIds,
        Set<String> extraIds
) {

    /**
     * 判断索引内容是否与期望集合完全一致（既无缺失也无多余）。
     */
    public boolean consistent() {
        return missingIds.isEmpty() && extraIds.isEmpty();
    }
}

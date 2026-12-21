package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 资格名单批量操作结果，返回新增/更新数量和撤销数量。
 */
public record EntryGrantBatchVO(
        @JsonProperty("upserted_count") int upsertedCount,
        @JsonProperty("revoked_count") int revokedCount
) {
}

package com.campus.contest.searchsync.model;

import java.time.LocalDateTime;

/**
 * MySQL 查询出的扁平化搜索行。
 *
 * <p>它不是最终 ES 文档：statusCode 仍是数字，时间仍是 LocalDateTime，
 * 由 ContestDocumentMapper 转换成索引约定格式。</p>
 */
public record ContestSearchRow(
        long editionId,
        long contestId,
        String contestName,
        String seriesCode,
        String category,
        String categoryName,
        String level,
        String organizer,
        String intro,
        String editionName,
        int year,
        int statusCode,
        String visibility,
        Long ownerOrgId,
        Long schoolId,
        String provinceCode,
        LocalDateTime registerDeadline,
        LocalDateTime workDeadline,
        LocalDateTime updatedAt
) {
}

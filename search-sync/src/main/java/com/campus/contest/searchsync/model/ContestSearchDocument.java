package com.campus.contest.searchsync.model;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 写入 Elasticsearch 的最终文档模型。
 *
 * <p>一条记录对应一个 contest_edition。Jackson 的 SNAKE_CASE 配置会把
 * Java 驼峰字段写成 ES mapping 中的下划线字段。</p>
 */
public record ContestSearchDocument(
        String editionId,
        String contestId,
        String contestName,
        String seriesCode,
        String category,
        String categoryName,
        String level,
        String organizer,
        String intro,
        String editionName,
        int year,
        String status,
        String visibility,
        String ownerOrgId,
        String schoolId,
        String provinceCode,
        OffsetDateTime registerDeadline,
        OffsetDateTime workDeadline,
        OffsetDateTime updatedAt,
        Map<String, Object> suggest
) {
    /**
     * 生成 completion suggester 的输入。
     *
     * <p>只允许竞赛名和届次名；两者相同时避免重复。weight 是 completion
     * 的候选权重，不是正式搜索 BM25 的字段权重。</p>
     */
    public static Map<String, Object> suggest(String contestName, String editionName) {
        List<String> inputs = contestName.equals(editionName)
                ? List.of(contestName)
                : List.of(contestName, editionName);
        return Map.of("input", inputs, "weight", 10);
    }
}

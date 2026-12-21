package com.campus.contest.searchsync.model;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 写入 Elasticsearch 的最终文档模型。
 *
 * <p>一条记录对应一个 contest_edition。Jackson 的 SNAKE_CASE 配置会把
 * Java 驼峰字段写成 ES mapping 中的下划线字段。</p>
 *
 * @param editionId        ES 文档 _id，也用于去重和删除
 * @param contestId        竞赛系列 ID 字符串
 * @param contestName      竞赛名称，全文检索权重最高
 * @param seriesCode       竞赛系列编码，keyword 精确字段
 * @param category         分类编码，精准筛选字段
 * @param categoryName     分类中文名，支持全文检索
 * @param level            SCHOOL/PROVINCE/NATIONAL
 * @param organizer        主办方
 * @param intro            竞赛简介，全文检索最低权重
 * @param editionName      届次名称
 * @param year             届次年份
 * @param status           REGISTERING/ARCHIVED 等枚举名
 * @param visibility       PUBLIC/SCHOOL/PROVINCE/UNLISTED/DRAFT
 * @param ownerOrgId       主办组织 ID 字符串
 * @param schoolId         学校 ID 字符串，可为 null
 * @param provinceCode     省份编码，可为 null
 * @param registerDeadline 报名截止时间，带 +08:00
 * @param workDeadline     作品截止时间，带 +08:00
 * @param updatedAt        最近更新时间，带 +08:00
 * @param suggest          completion 联想输入，只包含竞赛名和届次名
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
     * 的候选权重，不是正式搜索 BM25 的字段权重。该字段只影响联想排序，
     * 绝不作为权限判断依据。</p>
     */
    public static Map<String, Object> suggest(String contestName, String editionName) {
        List<String> inputs = contestName.equals(editionName)
                ? List.of(contestName)
                : List.of(contestName, editionName);
        return Map.of("input", inputs, "weight", 10);
    }
}

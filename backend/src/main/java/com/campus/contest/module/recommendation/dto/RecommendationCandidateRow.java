package com.campus.contest.module.recommendation.dto;

import java.time.LocalDateTime;

/**
 * 推荐候选查询的数据库行。
 *
 * <p>这里只承载推荐展示需要的竞赛/届次快照。是否符合初步资格由 SQL 完成，
 * 本对象不保存“最终可报名”结论；最终资格仍由正式报名服务判断。</p>
 */
public record RecommendationCandidateRow(
        /** 精确到具体届次，推荐结果和详情跳转都必须使用该 ID。 */
        Long editionId,
        /** 竞赛系列 ID，用于排除学生刚浏览过的系列。 */
        Long contestId,
        /** 具体届次名称，不能只展示竞赛名称。 */
        String editionName,
        /** 竞赛系列名称。 */
        String contestName,
        /** 系列编码，用于稳定识别同一竞赛的不同届次。 */
        String seriesCode,
        /** SCHOOL、PROVINCE 或 NATIONAL。 */
        String level,
        /** 竞赛主档上的真实分类编码。 */
        String category,
        /** 报名截止时间，也是候选排序的第一关键字。 */
        LocalDateTime registerDeadline
) {
}

package com.campus.contest.module.dashboard.dto;

import java.time.LocalDateTime;

/**
 * 即将截止届次的数据库查询行对象。
 *
 * <p>由 {@code DashboardMapper#selectUpcomingDeadlines} 映射，只包含总览接口
 * “即将截止”列表需要的届次与所属竞赛基本信息；时间字段为数据库本地时间，
 * 由服务层按上海业务时区补充偏移量后再输出。</p>
 */
public record DashboardDeadlineRow(
        /** 届次主键 ID。 */
        Long editionId,
        /** 届次名称。 */
        String editionName,
        /** 所属竞赛系列名称。 */
        String contestName,
        /** 届次级别（SCHOOL、PROVINCE 或 NATIONAL）。 */
        String level,
        /** 报名截止时间，数据库本地时间，按 Asia/Shanghai 解释。 */
        LocalDateTime registerDeadline
) {
}

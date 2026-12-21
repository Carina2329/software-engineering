package com.campus.contest.module.dashboard.dto;

/**
 * 按竞赛级别分组的届次数量查询行对象。
 *
 * <p>由 {@code DashboardMapper#selectLevelDistribution} 的 {@code GROUP BY level}
 * 结果映射，服务层据此补齐 SCHOOL、PROVINCE、NATIONAL 三个固定级别，缺失级别
 * 的数量补 0。</p>
 */
public record DashboardLevelCountRow(
        /** 届次级别编码（SCHOOL、PROVINCE 或 NATIONAL）。 */
        String level,
        /** 该级别下符合条件的届次数量。 */
        long count
) {
}

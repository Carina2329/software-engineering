package com.campus.contest.module.dashboard.vo;

/**
 * 数字大屏竞赛级别分布项。
 *
 * <p>每个固定级别（SCHOOL、PROVINCE、NATIONAL）对应一条记录，即使数据库
 * 中没有该级别数据也会输出数量为 0 的条目。</p>
 */
public record DashboardLevelDistributionVO(
        /** 竞赛级别编码。 */
        String level,
        /** 该级别下的届次数量。 */
        long count
) {
}

package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 数字大屏总览中的竞赛运营指标。
 *
 * <p>包含竞赛系列数量、已发布届次数量以及按级别划分的届次分布。紧凑构造器
 * 会把空的级别分布列表归一为空不可变列表，避免前端处理 null。</p>
 */
public record DashboardContestOperationsVO(
        /** 未删除的竞赛系列数量。 */
        @JsonProperty("contest_series_count") long contestSeriesCount,
        /** 已发布（非草稿）的届次数量。 */
        @JsonProperty("published_edition_count") long publishedEditionCount,
        /** 按固定级别顺序输出的届次级别分布。 */
        @JsonProperty("level_distribution") List<DashboardLevelDistributionVO> levelDistribution
) {
    /** 归一化级别分布：为 null 时使用空列表，否则复制为不可变列表。 */
    public DashboardContestOperationsVO {
        levelDistribution = levelDistribution == null ? List.of() : List.copyOf(levelDistribution);
    }
}

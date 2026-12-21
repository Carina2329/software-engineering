package com.campus.contest.module.contest.vo;

import com.campus.contest.module.contest.entity.ContestDO;
import com.fasterxml.jackson.annotation.JsonProperty;

/** 竞赛系列分页列表中的单条展示数据。 */
public record ContestItemVO(
        String id,
        @JsonProperty("contest_name") String contestName,
        String level,
        String organizer,
        @JsonProperty("series_code") String seriesCode,
        String category,
        @JsonProperty("category_name") String categoryName
) {
    /** 将竞赛实体与分类中文名合并成前端列表项。 */
    public static ContestItemVO from(ContestDO contest, String categoryName) {
        return new ContestItemVO(
                String.valueOf(contest.getId()),
                contest.getContestName(),
                contest.getLevel(),
                contest.getOrganizer(),
                contest.getSeriesCode(),
                contest.getCategory(),
                categoryName
        );
    }
}

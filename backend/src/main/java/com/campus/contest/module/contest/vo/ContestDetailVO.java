package com.campus.contest.module.contest.vo;

import com.campus.contest.module.contest.entity.ContestDO;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 竞赛系列详情响应。
 *
 * @param editions 该系列下当前用户有权看到的届次 ID 列表
 * @param categoryName 分类字典翻译后的中文名称，未知编码时可为空
 */
public record ContestDetailVO(
        String id,
        @JsonProperty("contest_name") String contestName,
        String level,
        String organizer,
        String intro,
        int version,
        List<String> editions,
        @JsonProperty("series_code") String seriesCode,
        String category,
        @JsonProperty("category_name") String categoryName
) {
    /** 把数据库实体转换为接口对象，并统一把 Long ID 转成字符串避免 JavaScript 精度丢失。 */
    public static ContestDetailVO from(ContestDO contest, List<String> editions, String categoryName) {
        return new ContestDetailVO(
                String.valueOf(contest.getId()),
                contest.getContestName(),
                contest.getLevel(),
                contest.getOrganizer(),
                contest.getIntro(),
                contest.getVersion(),
                editions,
                contest.getSeriesCode(),
                contest.getCategory(),
                categoryName
        );
    }
}

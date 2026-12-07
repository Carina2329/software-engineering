package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * 一条可直接跳转到届次详情的推荐结果。
 *
 * <p>字段中特意没有 {@code can_register}。推荐服务只完成当前阶段的初步资格
 * 筛选，页面只能表达“当前开放报名”，不能向学生承诺最终一定能够提交报名。</p>
 */
public record RecommendationItemVO(
        /** 具体届次 ID，也是前端详情路由使用的业务 ID。 */
        @JsonProperty("edition_id") String editionId,
        /** 具体届次名称，避免同名竞赛下无法区分年份或场次。 */
        @JsonProperty("edition_name") String editionName,
        /** 所属竞赛系列 ID。 */
        @JsonProperty("contest_id") String contestId,
        /** 竞赛系列名称。 */
        @JsonProperty("contest_name") String contestName,
        /** 竞赛系列编码。 */
        @JsonProperty("series_code") String seriesCode,
        /** 届次级别：SCHOOL、PROVINCE 或 NATIONAL。 */
        String level,
        /** 竞赛分类编码。 */
        String category,
        /** 竞赛分类中文名称。 */
        @JsonProperty("category_name") String categoryName,
        /** 当前报名截止时间，使用 Asia/Shanghai 业务时区输出。 */
        @JsonProperty("register_deadline") OffsetDateTime registerDeadline,
        /** 查询时刻是否仍处于报名开放状态。 */
        @JsonProperty("registration_open") boolean registrationOpen,
        /** 是否通过当前阶段可判断的初步资格条件，不等于最终报名资格。 */
        @JsonProperty("preliminarily_eligible") boolean preliminarilyEligible,
        /** 向学生解释该条推荐为何出现的文本。 */
        String reason
) {
}

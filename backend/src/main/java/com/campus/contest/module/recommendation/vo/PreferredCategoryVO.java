package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 当前用户在最近 7 天内最突出的分类偏好。
 *
 * <p>{@code view_count} 是 Redis 中已完成窗口的浏览次数之和，不是单次点击后
 * 立即累加的计数器。前端可以展示 reason 解释推荐依据，但不能把它解释成模型
 * 训练结果。</p>
 */
public record PreferredCategoryVO(
        /** 竞赛分类字典值，例如 MATH_MODELING。 */
        String category,
        /** 分类的中文展示名。 */
        @JsonProperty("category_name") String categoryName,
        /** 最近 7 天窗口内该分类的浏览次数总和。 */
        @JsonProperty("view_count") long viewCount,
        /** 面向学生展示的可解释推荐理由。 */
        String reason
) {
}

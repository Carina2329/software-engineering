package com.campus.contest.module.recommendation.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * EP-101 的完整响应。
 *
 * <p>无偏好是正常业务状态：前两个业务字段分别为 null 和空列表。前端应隐藏
 * 整个推荐区，而不是生成默认兴趣或显示无关的报名提醒。</p>
 */
public record RecommendationVO(
        /** 当前最突出的分类偏好；没有有效偏好时为 null。 */
        @JsonProperty("preferred_category") PreferredCategoryVO preferredCategory,
        /** 按截止时间排序、最多 3 条的具体届次推荐。 */
        List<RecommendationItemVO> recommendations,
        /** 服务端生成响应的时间，用于排查实时特征没有及时刷新的问题。 */
        @JsonProperty("generated_at") OffsetDateTime generatedAt
) {
}

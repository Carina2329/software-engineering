package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 数字大屏总览的基础汇总指标。
 *
 * <p>包含有效学校数、启用用户数、报名中届次数和待审核学校归属申请数四项
 * 核心计数。</p>
 */
public record DashboardSummaryVO(
        /** 有效学校数量（SCHOOL 类型、启用、未删除且省份编码有效）。 */
        @JsonProperty("effective_school_count") long effectiveSchoolCount,
        /** 启用且未删除的用户数量。 */
        @JsonProperty("active_user_count") long activeUserCount,
        /** 当前处于报名阶段的届次数量。 */
        @JsonProperty("registering_edition_count") long registeringEditionCount,
        /** 待审核的学校归属申请数量。 */
        @JsonProperty("pending_affiliation_count") long pendingAffiliationCount
) {
}

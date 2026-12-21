package com.campus.contest.module.review.mapper;

/**
 * 排名展示用的学校名称投影（{@link ReviewRankingMapper#selectSchools} 的查询结果）。
 *
 * <p><b>【功能说明】</b>只包含 schoolId 与学校名称 orgName 两列；
 * Service 用 schoolId -> orgName 的映射给排名条目补齐“学校”列，避免逐条查询学校表。</p>
 *
 * @param schoolId 学校 ID（organization.id）
 * @param orgName  学校显示名称（organization.org_name）
 */
public record ReviewRankingSchoolRow(
        Long schoolId,
        String orgName
) {
}
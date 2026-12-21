package com.campus.contest.module.contest.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 单个学校的名额使用情况：上限为空表示未设上限，used_teams 是当前已占用队伍数。 */
public record EditionSchoolQuotaVO(
        @JsonProperty("school_id") String schoolId,
        @JsonProperty("max_teams") Integer maxTeams,
        @JsonProperty("used_teams") int usedTeams
) {
}

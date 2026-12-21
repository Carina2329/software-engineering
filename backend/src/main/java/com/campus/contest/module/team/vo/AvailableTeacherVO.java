package com.campus.contest.module.team.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 可用教师响应项，包含教师 ID、姓名、学校、学院和职称。
 */
public record AvailableTeacherVO(
        String id,
        @JsonProperty("real_name") String realName,
        @JsonProperty("school_id") String schoolId,
        @JsonProperty("school_name") String schoolName,
        String college,
        String title
) {
}

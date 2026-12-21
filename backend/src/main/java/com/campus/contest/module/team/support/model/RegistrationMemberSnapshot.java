package com.campus.contest.module.team.support.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 保存在报名记录中的人员快照，用于校验当前成员与提交时是否一致。
 */
public record RegistrationMemberSnapshot(
        @JsonProperty("member_id") Long memberId,
        @JsonProperty("user_id") Long userId,
        @JsonProperty("member_name") String memberName,
        @JsonProperty("school_id") Long schoolId,
        @JsonProperty("student_no") String studentNo,
        @JsonProperty("is_leader") boolean leader
) {
}

package com.campus.contest.module.team.dto;

import com.campus.contest.common.crypto.EncryptedField;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 队伍成员输入项。
 *
 * <p>member_name、school_id 必填；student_no 声明 {@code @EncryptedField}，请求解密后再执行
 * {@code @NotBlank} 与 {@code @Size(max = 20)} 校验，不接收明文回退。</p>
 */
@Data
public class TeamMemberInput {

    @JsonProperty("member_id")
    private String memberId;

    @NotBlank
    @Size(max = 32)
    @JsonProperty("member_name")
    private String memberName;

    @NotBlank
    @JsonProperty("school_id")
    private String schoolId;

    @EncryptedField
    @NotBlank
    @Size(max = 20)
    @JsonProperty("student_no")
    private String studentNo;
}

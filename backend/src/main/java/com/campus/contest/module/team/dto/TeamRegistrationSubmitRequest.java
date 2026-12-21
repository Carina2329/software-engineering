package com.campus.contest.module.team.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 报名提交请求；包含队伍乐观锁 version、指导教师、赛道和可选备注。
 */
@Data
public class TeamRegistrationSubmitRequest {

    @NotNull
    @JsonProperty("version")
    private Integer version;

    @JsonProperty("teacher_id")
    private String teacherId;

    @JsonProperty("track_id")
    private String trackId;

    @Size(max = 500)
    @JsonProperty("remark")
    private String remark;
}

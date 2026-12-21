package com.campus.contest.module.team.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建队伍请求；team_name 必填且不超过 64 个字符，version 用于接口契约兼容。
 */
@Data
public class TeamCreateRequest {

    @NotBlank
    @Size(max = 64)
    @JsonProperty("team_name")
    private String teamName;

    @JsonProperty("version")
    private Integer version;
}

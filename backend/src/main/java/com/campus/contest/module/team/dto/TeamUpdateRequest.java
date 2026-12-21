package com.campus.contest.module.team.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 更新队伍请求；支持修改队名和最多 4 名普通成员，version 用于乐观锁，成员学号走字段加密。
 */
@Data
public class TeamUpdateRequest {

    @JsonProperty("team_name")
    private String teamName;

    @NotNull
    @JsonProperty("version")
    private Integer version;

    @Valid
    @Size(max = 4)
    @JsonProperty("members")
    private List<TeamMemberInput> members;
}

package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * EP-007 修改用户状态和角色请求。
 * 只提交 status 或 role_codes 中的一项或两项，version 必须携带。
 * role_codes 允许不传（null），但传了就不能是空数组，避免把用户变成无角色账号。
 */
@Data
public class UserAccessUpdateRequest {

    @Min(value = 0, message = "status 只能是 0 或 1")
    @Max(value = 1, message = "status 只能是 0 或 1")
    @JsonProperty("status")
    private Integer status;

    @Size(min = 1, message = "role_codes 不能为空数组")
    @JsonProperty("role_codes")
    private List<String> roleCodes;

    @NotNull(message = "version 不能为空")
    @Min(value = 0, message = "version 必须为非负整数")
    @JsonProperty("version")
    private Integer version;
}
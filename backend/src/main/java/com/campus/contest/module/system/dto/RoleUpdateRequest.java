package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * EP-075 修改角色请求，字段与 docs/api/openapi-v1.json 的 RoleUpdateRequest 一致。
 * version 必须携带，用于乐观锁校验；role_name 与 data_scope 可选，
 * “至少提交一项”仍由 Service 校验（不能在对 null 字段加 @NotBlank 的前提下表达）。
 */
@Data
public class RoleUpdateRequest {

    @Size(min = 1, max = 32, message = "role_name 长度必须为 1-32")
    @JsonProperty("role_name")
    private String roleName;

    @JsonProperty("data_scope")
    private String dataScope;

    @NotNull(message = "version 不能为空")
    @Min(value = 0, message = "version 必须为非负整数")
    @JsonProperty("version")
    private Integer version;
}
package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * EP-078 替换角色权限请求，字段与 docs/api/openapi-v1.json 的 RolePermissionUpdateRequest 一致。
 * menu_ids 必须出现（@NotNull），但允许传空数组，表示清空该角色的全部权限。
 */
@Data
public class RolePermissionUpdateRequest {

    @NotNull(message = "menu_ids 不能为空")
    @JsonProperty("menu_ids")
    private List<String> menuIds;

    @NotNull(message = "version 不能为空")
    @Min(value = 0, message = "version 必须为非负整数")
    @JsonProperty("version")
    private Integer version;
}
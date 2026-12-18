package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * EP-074 创建角色请求，字段与 docs/api/openapi-v1.json 的 RoleCreateRequest 一致。
 *
 * 字段级基础校验由 Bean Validation 负责（与 Service 规则保持一致）：
 * - role_code 必填，2～16 位，大写字母开头，其余只能是大写字母、数字或下划线；
 * - role_name 必填，1～32 位；
 * - data_scope 必填，具体枚举与大小写归一化仍由 Service 校验。
 */
@Data
public class RoleCreateRequest {

    @NotBlank(message = "role_code 不能为空")
    @Size(min = 2, max = 16, message = "role_code 长度必须为 2-16 位")
    @Pattern(
            regexp = "^[A-Z][A-Z0-9_]{1,15}$",
            message = "role_code 必须为 2-16 位大写字母、数字或下划线，且以大写字母开头"
    )
    @JsonProperty("role_code")
    private String roleCode;

    @NotBlank(message = "role_name 不能为空")
    @Size(min = 1, max = 32, message = "role_name 长度必须为 1-32")
    @JsonProperty("role_name")
    private String roleName;

    @NotBlank(message = "data_scope 不能为空")
    @JsonProperty("data_scope")
    private String dataScope;
}
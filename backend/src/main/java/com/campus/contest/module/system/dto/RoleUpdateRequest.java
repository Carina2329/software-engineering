package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * EP-075 修改角色请求体（PATCH /api/v1/roles/{role_id}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 角色管理 → 请求体 DTO。</li>
 *   <li>字段：{@code role_name}（可选）、{@code data_scope}（可选）、{@code version}（必填）。</li>
 *   <li>校验分担：本 DTO 校验 version 必填非负与 role_name 长度上限；
 *       「role_name 与 data_scope 至少提交一项」由 RoleServiceImpl 负责（无法用注解表达“二选一”）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>PATCH 是局部更新：允许只提交其中一个字段，未提交（null）的字段保持库内原值；</li>
 *   <li>因此 role_name / data_scope 不能加 @NotBlank，否则合法的局部更新会被误拒；</li>
 *   <li>version 是乐观锁依据，必须由前端带回，用于 Service 的 updateById 条件更新。</li>
 * </ul>
 */
@Data
public class RoleUpdateRequest {

    /** 角色名称：可选；若提交则长度 1～32，空值/纯空白由 Service 归一化后拒绝。 */
    @Size(min = 1, max = 32, message = "role_name 长度必须为 1-32") // 可选字段不能加 @NotBlank，只约束长度
    @JsonProperty("role_name") // 契约字段名
    private String roleName;

    /** 数据范围：可选；枚举与大小写归一由 Service 校验。 */
    @JsonProperty("data_scope") // 契约字段名
    private String dataScope;

    /** 乐观锁版本号：必填，必须为非负整数。 */
    @NotNull(message = "version 不能为空") // 不能缺失
    @Min(value = 0, message = "version 必须为非负整数") // 不能为负数
    @JsonProperty("version") // 契约字段名
    private Integer version;
}
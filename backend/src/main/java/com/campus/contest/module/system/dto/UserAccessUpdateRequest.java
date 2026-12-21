package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * EP-007 修改用户状态和角色请求体（PATCH /api/v1/users/{user_id}）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 用户管理 → 请求体 DTO。</li>
 *   <li>字段：{@code status}（可选，0/1）、{@code role_codes}（可选，传了就不能是空数组）、
 *       {@code version}（必填非负）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>只提交 status 或 role_codes 中的一项或两项；两者都未提交由 Service 拒绝；</li>
 *   <li>role_codes 允许不传（null，表示不改角色），但传了就不能是空数组，避免把用户变成无角色账号；</li>
 *   <li>角色编码是否存在、大小写归一化、用户乐观锁更新与旧会话撤销由 UserAccessServiceImpl 负责。</li>
 * </ul>
 */
@Data
public class UserAccessUpdateRequest {

    /** 账号状态：可选，只能是 0（禁用）或 1（启用）。 */
    @Min(value = 0, message = "status 只能是 0 或 1") // 下界：不能小于 0
    @Max(value = 1, message = "status 只能是 0 或 1") // 上界：不能大于 1
    @JsonProperty("status") // 契约字段名
    private Integer status;

    /** 角色编码列表：可选；不传表示不改角色，传了则至少包含 1 个元素。 */
    @Size(min = 1, message = "role_codes 不能为空数组") // null 可以通过；空数组会被判为校验失败
    @JsonProperty("role_codes") // 契约字段名
    private List<String> roleCodes;

    /** 目标用户的乐观锁版本号：必填，必须为非负整数。 */
    @NotNull(message = "version 不能为空") // 不能缺失
    @Min(value = 0, message = "version 必须为非负整数") // 不能为负数
    @JsonProperty("version") // 契约字段名
    private Integer version;
}
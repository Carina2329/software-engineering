package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * EP-078 替换角色权限请求体（PUT /api/v1/roles/{role_id}/menus）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 角色授权 → 请求体 DTO。</li>
 *   <li>字段：{@code menu_ids}（必填，可为空数组）、{@code version}（必填非负）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>menu_ids 只加 @NotNull 而刻意不加 @NotEmpty：空数组是合法业务语义——表示清空该角色的全部权限；</li>
 *   <li>数组元素的合法性（非空、数字 ID、菜单存在且启用）由 RoleServiceImpl.normalizeMenuIds /
 *       ensureMenusUsable 校验；</li>
 *   <li>version 用于角色表乐观锁更新，保证并发授权不会互相覆盖。</li>
 * </ul>
 */
@Data
public class RolePermissionUpdateRequest {

    /** 授权菜单/权限资源 ID 列表：必填，可为空数组（表示清空权限），元素为字符串形式的数字 ID。 */
    @NotNull(message = "menu_ids 不能为空") // 只要求出现，不要求非空数组；空数组 = 清空该角色权限
    @JsonProperty("menu_ids") // 契约字段名
    private List<String> menuIds;

    /** 角色乐观锁版本号：必填，必须为非负整数。 */
    @NotNull(message = "version 不能为空") // 不能缺失
    @Min(value = 0, message = "version 必须为非负整数") // 不能为负数
    @JsonProperty("version") // 契约字段名
    private Integer version;
}
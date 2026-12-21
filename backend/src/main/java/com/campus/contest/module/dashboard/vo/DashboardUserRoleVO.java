package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 数字大屏用户角色分布项。
 *
 * <p>对应一个未删除角色及其在当前时刻有效分配的用户数量。</p>
 */
public record DashboardUserRoleVO(
        /** 角色编码。 */
        @JsonProperty("role_code") String roleCode,
        /** 角色名称。 */
        @JsonProperty("role_name") String roleName,
        /** 该角色当前有效分配的用户数量。 */
        @JsonProperty("user_count") long userCount
) {
}

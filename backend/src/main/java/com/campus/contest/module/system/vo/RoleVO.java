package com.campus.contest.module.system.vo;

import com.campus.contest.module.system.entity.SysRoleDO;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * EP-073 / EP-074 角色响应，对应 OpenAPI 的 Role。
 * 字段：id（字符串化避免 JS 大整数精度丢失）、role_code、role_name、data_scope、version（EP-075/EP-078 的乐观锁版本）。
 */
@Data
public class RoleVO {

    private String id;

    @JsonProperty("role_code")
    private String roleCode;

    @JsonProperty("role_name")
    private String roleName;

    @JsonProperty("data_scope")
    private String dataScope;

    private Integer version;

    /** 实体 → 响应转换：Long 主键转字符串，其余字段同名拷贝（只暴露契约字段，不含 deleted/审计列）。 */
    public static RoleVO from(SysRoleDO role) {
        RoleVO vo = new RoleVO();
        vo.setId(role.getId() == null ? null : String.valueOf(role.getId()));
        vo.setRoleCode(role.getRoleCode());
        vo.setRoleName(role.getRoleName());
        vo.setDataScope(role.getDataScope());
        vo.setVersion(role.getVersion());
        return vo;
    }
}

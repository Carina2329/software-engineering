package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * sys_user_role 表实体：用户 → 角色授权关系，按 scopeType + scopeId 区分全局基础角色与数据范围授权。
 *
 * <p><b>【功能说明】</b></p>
 * <ul>
 *   <li>全局基础角色：scopeType='GLOBAL'、scopeId=0，由 EP-007（UserAccessServiceImpl）通过
 *       SysUserRoleMapper#upsertBaseRole / #deleteBaseRolesExcept 维护，只替换基础角色，不触碰范围授权。</li>
 *   <li>组织/省份/赛事范围角色：其他 scopeType/scopeId，由组织与范围权限任务（EP-090/EP-091）维护。</li>
 *   <li>字段含义：status=1 启用/0 停用；validFrom/validTo 有效期（可空表示长期）；deleted 为 @TableLogic 逻辑删除；
 *       version 为 @Version 乐观锁（原生 upsert SQL 中手动 version = version + 1）。</li>
 *   <li>读取：AuthorizationSnapshotServiceImpl 按 userId 汇总有效角色编码、权限码与数据范围，写入登录会话。</li>
 * </ul>
 */
@Data
@TableName("sys_user_role")
public class SysUserRoleDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long roleId;
    private String scopeType;
    private Long scopeId;
    private Integer status;
    private LocalDateTime validFrom;
    private LocalDateTime validTo;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    @Version
    private Integer version;
}

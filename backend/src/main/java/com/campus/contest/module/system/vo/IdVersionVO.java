package com.campus.contest.module.system.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * EP-007 / EP-075 / EP-004 写操作响应：资源 ID 与更新后的乐观锁版本号。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 / 个人档案 → system 模块通用写响应 VO。</li>
 *   <li>使用方：RoleServiceImpl.updateRole（返回角色 ID + 新 version）、
 *       UserAccessServiceImpl.updateUserAccess（返回用户 ID + 新 version）、
 *       ProfileServiceImpl.updateMyProfile（返回用户 ID + 新 version）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>所有乐观锁写操作成功后统一返回“ID + 新版本号”，前端用新版本号继续下一次修改，避免 409 冲突；</li>
 *   <li>两个字段都以字符串/整数直接序列化，保持与 OpenAPI 契约一致。</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class IdVersionVO {

    /** 被修改资源的 ID（字符串形式，避免前端大整数精度问题）。 */
    private String id;

    /** 更新后的乐观锁版本号。 */
    private Integer version;
}
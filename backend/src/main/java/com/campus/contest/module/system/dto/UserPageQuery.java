package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * EP-005 用户列表查询条件（GET /api/v1/users 的 Query 参数绑定对象）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 用户管理 → 查询条件 DTO。</li>
 *   <li>字段：分页参数 page/size、排序 sort、筛选 username/user_type/status。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>本类只承载绑定的原始值，参数合法性（分页范围、status 取值、sort 白名单）由
 *       UserAccessServiceImpl.pageUsers 校验，避免查询参数绕过校验直接拼接进 SQL；</li>
 *   <li>排序字段只接受白名单（id、username、status、created_at、updated_at），
 *       禁止前端直接传 SQL 片段。</li>
 * </ul>
 */
@Data
public class UserPageQuery {

    /** 页码，从 1 开始；缺省时 Service 取默认值 1。 */
    private Integer page;

    /** 每页条数，缺省时 Service 取默认值 20，上限 100。 */
    private Integer size;

    /** 排序字段，前缀 "-" 表示降序，例如 "-created_at"；只接受白名单字段。 */
    private String sort;

    /** 用户名筛选关键字（模糊匹配）。 */
    private String username;

    /** 用户类型筛选（ADMIN/TEACHER/REVIEWER/STUDENT），由用户角色推导，不是库内字段。 */
    @JsonProperty("user_type") // 契约字段名
    private String userType;

    /** 账号状态筛选：0 禁用 / 1 启用；不传表示不筛选。 */
    private Integer status;
}
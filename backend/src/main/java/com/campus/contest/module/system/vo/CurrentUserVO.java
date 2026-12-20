package com.campus.contest.module.system.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * EP-003 GET /api/v1/users/me 响应体。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限 / 个人档案 → system 模块响应 VO。</li>
 *   <li>组装链路：UserAccessServiceImpl.currentUserProfile() 先填基础字段、角色、数据范围与权限，
 *       UserController.currentUser() 再调用 ProfileServiceImpl.applyProfileFields(vo)
 *       补齐学生/教师专属字段、学校归属与 version。</li>
 *   <li>字段分组：
 *       <ul>
 *         <li>账号基础：id、username、real_name、user_type、college、major、grade；</li>
 *         <li>档案扩展：student_no（仅学生）、title（仅教师）、version（乐观锁）；</li>
 *         <li>学校归属：school_id、school_name、province_code、school_verified、
 *             school_verification_status、school_review_reason；</li>
 *         <li>授权摘要：skill_tags、roles、data_scopes、permissions。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>字段严格对应 docs/api/openapi-v1.json 中 EP-003 的 data 定义：</li>
 *   <li>BIZ-PROFILE-001 追加 student_no、title 与档案 version：</li>
 *   <li>- student_no 只在学生档案返回，教师档案为 null；</li>
 *   <li>- title 只在教师档案返回，学生档案为 null；</li>
 *   <li>- skill_tags 保持只读兼容，本任务不提供编辑入口。</li>
 *   <li>school_id 为空时所有学校状态字段均为 null，前端据此区分“尚未选校”与“已提交待审核”。</li>
 * </ul>
 */
@Data
public class CurrentUserVO {

    private String id;

    private String username;

    @JsonProperty("real_name")
    private String realName;

    @JsonProperty("user_type")
    private String userType;

    private String college;

    private String major;

    private String grade;

    /** 学号，仅学生档案使用；教师档案为 null */
    @JsonProperty("student_no")
    private String studentNo;

    /** 职称，仅教师档案使用；学生档案为 null */
    private String title;

    /** 所属学校 organization.id；未选校或平台级管理员为 null */
    @JsonProperty("school_id")
    private String schoolId;

    /** 所属学校显示名称，未选校为 null */
    @JsonProperty("school_name")
    private String schoolName;

    /** 所属学校所在省份编码，未选校为 null */
    @JsonProperty("province_code")
    private String provinceCode;

    /** 学校归属是否已由学校管理员确认（仅 VERIFIED 为 true） */
    @JsonProperty("school_verified")
    private Boolean schoolVerified = Boolean.FALSE;

    /**
     * 学校归属审核状态：PENDING / VERIFIED / REJECTED。
     * 未选校时返回 null，用于区分“尚未选择学校”和“已提交待审核”。
     */
    @JsonProperty("school_verification_status")
    private String schoolVerificationStatus;

    /** 学校归属驳回原因或审核说明；非 REJECTED 为 null */
    @JsonProperty("school_review_reason")
    private String schoolReviewReason;

    /** 档案乐观锁版本号，修改档案时必须回传 */
    private Integer version;

    @JsonProperty("skill_tags")
    private List<String> skillTags = new ArrayList<>();

    /** 角色编码 */
    private List<String> roles = new ArrayList<>();

    /** 数据范围，来自角色上的 data_scope 字段 */
    @JsonProperty("data_scopes")
    private List<String> dataScopes = new ArrayList<>();

    /**
     * 当前角色合并后的权限编码，仅供前端展示；
     * 后端授权以 Redis 会话快照与 @PreAuthorize 为准。
     */
    private List<String> permissions = new ArrayList<>();
}

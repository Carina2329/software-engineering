package com.campus.contest.module.system.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * EP-004 PATCH /api/v1/users/me 请求体。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：个人档案 → 请求体 DTO（ProfileServiceImpl.doUpdateMyProfile 使用）。</li>
 *   <li>字段：7 个可编辑档案字段（real_name、student_no、college、major、grade、title、school_id）
 *       + version（乐观锁必填）。</li>
 *   <li>三个内部状态集合：
 *       <ul>
 *         <li>{@code presentFields}：请求体里实际出现过的字段名（由各 setter 写入）；</li>
 *         <li>{@code unexpectedFields}：请求体里出现但不在白名单内的字段名（由 @JsonAnySetter 收集）；</li>
 *         <li>version 是最普通的属性，不进 presentFields。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>只暴露个人档案冻结字段；username、password_hash、email、status、角色和权限都不在本 DTO 中声明，
 *       一旦客户端提交这些字段，会被 {@link #collectUnexpectedField(String, Object)} 收集，
 *       由 Service 统一返回 400 + 10001，避免“字段被静默忽略”造成越权假象。</li>
 *   <li>“字段出现过”与“字段值是否为 null”是两件事：每个 setter 先往 presentFields 记录字段名再赋值，
 *       这样教师提交 {@code {"student_no":""}} 或 {@code {"student_no":null}} 也会被 Service 判定为角色越界，
 *       而不是当成“没提交”静默忽略。</li>
 *   <li>Bean Validation 只做长度上限与 version 必填/非负；长度上限与 ProfileServiceImpl 常量保持一致；
 *       字段均不加 @NotBlank（可选字段），空值校验由 Service 按 presentFields 处理。</li>
 *   <li>@JsonProperty 用下划线字段名与 JSON 契约对齐，Java 属性保持驼峰。</li>
 * </ul>
 */
public class ProfileUpdateRequest {

    /** 字段名常量：姓名（与 JSON 字段名一致）。 */
    public static final String FIELD_REAL_NAME = "real_name";
    /** 字段名常量：学号。 */
    public static final String FIELD_STUDENT_NO = "student_no";
    /** 字段名常量：学院。 */
    public static final String FIELD_COLLEGE = "college";
    /** 字段名常量：专业。 */
    public static final String FIELD_MAJOR = "major";
    /** 字段名常量：年级。 */
    public static final String FIELD_GRADE = "grade";
    /** 字段名常量：职称。 */
    public static final String FIELD_TITLE = "title";
    /** 字段名常量：学校 ID。 */
    public static final String FIELD_SCHOOL_ID = "school_id";
    /** 字段名常量：版本号。 */
    public static final String FIELD_VERSION = "version";

    // 长度上限与 ProfileServiceImpl 的常量保持一致；均为可选字段（null 不校验），
    // 角色越界判断仍由 Service 按 presentFields 完成，这里不加 @NotBlank。
    /** 姓名：最大 32 字符。 */
    @Size(max = 32, message = "姓名长度不能超过 32 个字符") // 长度上限校验
    private String realName;
    /** 学号：最大 20 字符。 */
    @Size(max = 20, message = "学号长度不能超过 20 个字符") // 长度上限校验
    private String studentNo;
    /** 学院：最大 64 字符。 */
    @Size(max = 64, message = "学院长度不能超过 64 个字符") // 长度上限校验
    private String college;
    /** 专业：最大 64 字符。 */
    @Size(max = 64, message = "专业长度不能超过 64 个字符") // 长度上限校验
    private String major;
    /** 年级：最大 8 字符。 */
    @Size(max = 8, message = "年级长度不能超过 8 个字符") // 长度上限校验
    private String grade;
    /** 职称：最大 32 字符。 */
    @Size(max = 32, message = "职称长度不能超过 32 个字符") // 长度上限校验
    private String title;
    /** 学校 ID：字符串形式，由 Service 的 parseSchoolId 解析为正整数。 */
    private String schoolId;

    /** 乐观锁版本号：必填且为非负整数。 */
    @NotNull(message = "version 不能为空") // 必填校验
    @Min(value = 0, message = "version 必须为非负整数") // 非负校验
    private Integer version;

    /** 请求体中出现过的档案字段名，用于区分“未提交”和“提交了空值” */
    private final Set<String> presentFields = new LinkedHashSet<>();

    /** 请求体中出现但不在档案白名单内的字段名，仅用于拒绝越界修改 */
    private final List<String> unexpectedFields = new ArrayList<>();

    /** 读取姓名。 */
    @JsonProperty(FIELD_REAL_NAME)
    public String getRealName() {
        return realName;
    }

    /** 设置姓名：先登记“请求体中出现过 real_name”，再赋值。 */
    @JsonProperty(FIELD_REAL_NAME)
    public void setRealName(String realName) {
        presentFields.add(FIELD_REAL_NAME);
        this.realName = realName;
    }

    /** 读取学号。 */
    @JsonProperty(FIELD_STUDENT_NO)
    public String getStudentNo() {
        return studentNo;
    }

    /** 设置学号：先登记“请求体中出现过 student_no”，再赋值。 */
    @JsonProperty(FIELD_STUDENT_NO)
    public void setStudentNo(String studentNo) {
        presentFields.add(FIELD_STUDENT_NO);
        this.studentNo = studentNo;
    }

    /** 读取学院。 */
    @JsonProperty(FIELD_COLLEGE)
    public String getCollege() {
        return college;
    }

    /** 设置学院：先登记“请求体中出现过 college”，再赋值。 */
    @JsonProperty(FIELD_COLLEGE)
    public void setCollege(String college) {
        presentFields.add(FIELD_COLLEGE);
        this.college = college;
    }

    /** 读取专业。 */
    @JsonProperty(FIELD_MAJOR)
    public String getMajor() {
        return major;
    }

    /** 设置专业：先登记“请求体中出现过 major”，再赋值。 */
    @JsonProperty(FIELD_MAJOR)
    public void setMajor(String major) {
        presentFields.add(FIELD_MAJOR);
        this.major = major;
    }

    /** 读取年级。 */
    @JsonProperty(FIELD_GRADE)
    public String getGrade() {
        return grade;
    }

    /** 设置年级：先登记“请求体中出现过 grade”，再赋值。 */
    @JsonProperty(FIELD_GRADE)
    public void setGrade(String grade) {
        presentFields.add(FIELD_GRADE);
        this.grade = grade;
    }

    /** 读取职称。 */
    @JsonProperty(FIELD_TITLE)
    public String getTitle() {
        return title;
    }

    /** 设置职称：先登记“请求体中出现过 title”，再赋值。 */
    @JsonProperty(FIELD_TITLE)
    public void setTitle(String title) {
        presentFields.add(FIELD_TITLE);
        this.title = title;
    }

    /** 读取学校 ID。 */
    @JsonProperty(FIELD_SCHOOL_ID)
    public String getSchoolId() {
        return schoolId;
    }

    /** 设置学校 ID：先登记“请求体中出现过 school_id”，再赋值。 */
    @JsonProperty(FIELD_SCHOOL_ID)
    public void setSchoolId(String schoolId) {
        presentFields.add(FIELD_SCHOOL_ID);
        this.schoolId = schoolId;
    }

    /** 读取版本号（不登记 presentFields）。 */
    @JsonProperty(FIELD_VERSION)
    public Integer getVersion() {
        return version;
    }

    /** 设置版本号（不登记 presentFields）。 */
    @JsonProperty(FIELD_VERSION)
    public void setVersion(Integer version) {
        this.version = version;
    }

    /** 该字段是否在请求体中出现过（值可以为 null 或空串） */
    @JsonIgnore // 不参与 JSON 序列化/反序列化
    public boolean hasField(String field) {
        return presentFields.contains(field);
    }

    /** 请求体中出现的全部字段名（含越界字段），用于审计与错误提示 */
    @JsonIgnore
    public Set<String> getPresentFields() {
        return presentFields;
    }

    /** 请求体中出现的越界字段名列表，用于 400 提示。 */
    @JsonIgnore
    public List<String> getUnexpectedFields() {
        return unexpectedFields;
    }

    /**
     * Jackson 对未在 DTO 中声明的字段的回调入口：只记录字段名，不保存值。
     * Service 会据此拒绝请求，而不是让未知字段被静默忽略。
     */
    @JsonAnySetter
    public void collectUnexpectedField(String name, Object value) {
        // 只记录字段名用于报错；字段值一律丢弃，避免敏感数据进入后续链路
        unexpectedFields.add(name);
    }
}
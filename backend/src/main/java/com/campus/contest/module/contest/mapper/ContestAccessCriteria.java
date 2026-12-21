package com.campus.contest.module.contest.mapper;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 竞赛/届次访问查询条件。
 *
 * <p>它把“当前登录用户能看什么”和“用户本次想筛选什么”合并后交给 SQL Provider：
 * 前者由授权服务生成，后者来自请求参数。两类条件分开保存，避免前端自行声明可见范围。</p>
 */
@Data
public class ContestAccessCriteria {

    /** 当前调用者是否拥有任一竞赛管理权限。 */
    private boolean manager;
    /** 管理员是否拥有全局范围，可直接查看全部数据。 */
    private boolean global;
    /** 管理员可管理的组织 ID 列表，对应届次的 owner_org_id。 */
    private List<Long> organizationIds = new ArrayList<>();
    /** 管理员可管理的省份代码列表。 */
    private List<Long> provinceCodes = new ArrayList<>();
    /** 管理员可管理的具体届次 ID；普通用户则代表经授权可访问的 UNLISTED 届次。 */
    private List<Long> eventIds = new ArrayList<>();
    /** 普通学生/教师所属学校，用来匹配 SCHOOL 可见范围。 */
    private Long viewerSchoolId;
    /** 普通用户所属省份，用来匹配 PROVINCE 可见范围。 */
    private Long viewerProvinceCode;

    /** 查询或操作的目标竞赛系列 ID。 */
    private Long contestId;
    /** 查询或操作的目标届次 ID。 */
    private Long editionId;
    /** 届次年份筛选条件。 */
    private Integer year;
    /** 届次状态数字筛选条件。 */
    private Integer status;
    /** 竞赛系列级别筛选条件。 */
    private String seriesLevel;
    /** 届次级别筛选条件。 */
    private String level;
    /** 主办组织筛选条件。 */
    private Long ownerOrgId;
    /** 省份筛选条件。 */
    private String provinceCode;
    /** 学校筛选条件。 */
    private Long schoolId;
    /** 可见范围筛选条件。 */
    private String visibility;
    /** 竞赛名称或主办方关键词。 */
    private String keyword;

    /** 已经过服务层白名单映射后的排序列名。 */
    private String sortColumn;
    /** 排序方向，只允许 ASC 或 DESC，默认 DESC。 */
    private String sortDirection = "DESC";
}

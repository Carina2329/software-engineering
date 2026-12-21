package com.campus.contest.module.contest.dto;

import lombok.Data;

/** 某竞赛系列下届次列表的分页和筛选参数。 */
@Data
public class EditionPageQuery {
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数，由服务层限制上限。 */
    private Integer size;
    /** 排序表达式，只允许服务层白名单中的字段。 */
    private String sort;
    /** 按举办年份筛选。 */
    private Integer year;
    /** 按届次状态筛选，如 DRAFT、REGISTERING。 */
    private String status;
    /** 按届次级别筛选。 */
    private String level;
    /** 按主办组织 ID 筛选。 */
    private String ownerOrgId;
    /** 按省级代码筛选。 */
    private String provinceCode;
    /** 按学校 ID 筛选。 */
    private String schoolId;
    /** 按可见范围筛选。 */
    private String visibility;
}

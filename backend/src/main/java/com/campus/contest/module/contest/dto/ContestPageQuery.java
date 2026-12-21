package com.campus.contest.module.contest.dto;

import lombok.Data;

/** 竞赛系列分页查询参数；page/size 为空时由服务层使用默认分页。 */
@Data
public class ContestPageQuery {
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数，服务层会限制最大值以防止一次拉取过多数据。 */
    private Integer size;
    /** 排序表达式，例如 sort=createdAt,desc；只接受白名单字段。 */
    private String sort;
    /** 按竞赛级别过滤。 */
    private String level;
    /** 按竞赛名称、编码等关键词过滤；查询 SQL 会按权限范围裁剪结果。 */
    private String keyword;
}

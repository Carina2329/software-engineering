package com.campus.contest.module.team.dto;

import lombok.Data;

/**
 * 队伍列表查询参数；支持分页、排序、状态、指导教师和关键字筛选，由服务层统一清洗。
 */
@Data
public class TeamPageQuery {

    private Integer page;
    private Integer size;
    private String sort;
    private String status;
    private String teacherId;
    private String keyword;
}

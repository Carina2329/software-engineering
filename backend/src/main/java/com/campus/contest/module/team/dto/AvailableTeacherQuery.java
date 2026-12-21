package com.campus.contest.module.team.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * 可用教师/审批教师分页查询参数；keyword 模糊匹配姓名或账号，page/size 由 Bean Validation 限制范围。
 */
@Data
public class AvailableTeacherQuery {

    private String keyword;

    @Min(1)
    private Integer page;

    @Min(1)
    @Max(50)
    private Integer size;
}

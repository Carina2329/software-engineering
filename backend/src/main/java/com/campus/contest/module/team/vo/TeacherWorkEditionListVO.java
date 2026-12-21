package com.campus.contest.module.team.vo;

import java.util.List;

/**
 * 教师工作台届次列表响应。
 */
public record TeacherWorkEditionListVO(
        List<TeacherWorkEditionItemVO> items,
        int total
) {
}

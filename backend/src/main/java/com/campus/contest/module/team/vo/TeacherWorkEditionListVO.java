package com.campus.contest.module.team.vo;

import java.util.List;

public record TeacherWorkEditionListVO(
        List<TeacherWorkEditionItemVO> items,
        int total
) {
}

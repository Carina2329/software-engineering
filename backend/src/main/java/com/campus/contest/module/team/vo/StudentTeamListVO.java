package com.campus.contest.module.team.vo;

import java.util.List;

public record StudentTeamListVO(
        List<StudentTeamItemVO> items,
        int total
) {
}

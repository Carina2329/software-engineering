package com.campus.contest.module.team.vo;

import java.util.List;

/**
 * 学生工作台队伍列表响应。
 */
public record StudentTeamListVO(
        List<StudentTeamItemVO> items,
        int total
) {
}

package com.campus.contest.module.team.service;

import com.campus.contest.module.team.vo.StudentTeamListVO;

/**
 * 学生个人工作台服务接口：返回当前登录学生作为队长的队伍汇总。
 */
public interface StudentWorkspaceService {

    StudentTeamListVO teams();
}

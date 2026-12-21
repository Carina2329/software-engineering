package com.campus.contest.module.team.service;

import com.campus.contest.module.team.vo.TeacherWorkEditionListVO;

/**
 * 教师个人工作台服务接口：返回当前教师待审批和已指导的届次汇总。
 */
public interface TeacherWorkspaceService {

    TeacherWorkEditionListVO workEditions();
}

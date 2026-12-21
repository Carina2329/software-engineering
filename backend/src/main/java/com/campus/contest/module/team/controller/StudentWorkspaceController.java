package com.campus.contest.module.team.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.team.service.StudentWorkspaceService;
import com.campus.contest.module.team.vo.StudentTeamListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生个人工作台接口（EP-124）。
 *
 * <p>实现方式：JWT 认证后由 {@code @PreAuthorize} 校验 {@code team:list}，调用
 * {@link com.campus.contest.module.team.service.StudentWorkspaceService} 汇总当前学生作为队长的
 * 队伍、届次和当前报名赛道，统一封装为 {@code Result}。</p>
 */
@RestController
@RequestMapping("/api/v1/students/me")
@RequiredArgsConstructor
public class StudentWorkspaceController {

    private final StudentWorkspaceService studentWorkspaceService;

    /** EP-124 */
    @GetMapping("/teams")
    @PreAuthorize("hasAuthority('team:list')")
    public Result<StudentTeamListVO> teams() {
        return Result.ok(studentWorkspaceService.teams());
    }
}

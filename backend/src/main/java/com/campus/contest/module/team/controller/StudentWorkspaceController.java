package com.campus.contest.module.team.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.team.service.StudentWorkspaceService;
import com.campus.contest.module.team.vo.StudentTeamListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

package com.campus.contest.module.team.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.team.service.TeacherWorkspaceService;
import com.campus.contest.module.team.vo.TeacherWorkEditionListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/teachers/me")
@RequiredArgsConstructor
public class TeacherWorkspaceController {

    private final TeacherWorkspaceService teacherWorkspaceService;

    /** EP-123 */
    @GetMapping("/work-editions")
    @PreAuthorize("hasAuthority('team:list') or hasAuthority('team:approve')")
    public Result<TeacherWorkEditionListVO> workEditions() {
        return Result.ok(teacherWorkspaceService.workEditions());
    }
}

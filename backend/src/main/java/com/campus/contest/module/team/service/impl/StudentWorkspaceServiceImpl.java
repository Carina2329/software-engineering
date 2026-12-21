package com.campus.contest.module.team.service.impl;

import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.team.enums.TeamStatus;
import com.campus.contest.module.team.mapper.StudentTeamMapper;
import com.campus.contest.module.team.mapper.StudentTeamMapper.StudentTeamRow;
import com.campus.contest.module.team.service.StudentWorkspaceService;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.vo.StudentTeamItemVO;
import com.campus.contest.module.team.vo.StudentTeamListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 学生个人工作台服务实现。
 *
 * <p>通过 {@link TeamAuthorizationService} 获取当前登录学生 ID，调用 {@code StudentTeamMapper}
 * 查询其担任队长的队伍并转换为 {@code StudentTeamItemVO}，按前端契约以字符串返回 ID。</p>
 */
@Service
@RequiredArgsConstructor
public class StudentWorkspaceServiceImpl implements StudentWorkspaceService {

    private final StudentTeamMapper studentTeamMapper;
    private final TeamAuthorizationService authorizationService;

    @Override
    public StudentTeamListVO teams() {
        Long studentId = authorizationService.currentUserId();
        List<StudentTeamItemVO> items = studentTeamMapper
                .selectByLeaderId(studentId)
                .stream()
                .map(this::toVO)
                .toList();
        return new StudentTeamListVO(items, items.size());
    }

    private StudentTeamItemVO toVO(StudentTeamRow row) {
        return new StudentTeamItemVO(
                String.valueOf(row.teamId()),
                row.teamName(),
                row.teamCode(),
                TeamStatus.fromDatabaseValue(row.teamStatus()).name(),
                row.memberCount() == null ? 0 : row.memberCount(),
                String.valueOf(row.editionId()),
                row.editionName(),
                row.year() == null ? 0 : row.year(),
                EditionStatus.fromDatabaseValue(row.editionStatus()).name(),
                String.valueOf(row.contestId()),
                row.contestName(),
                row.trackName()
        );
    }
}

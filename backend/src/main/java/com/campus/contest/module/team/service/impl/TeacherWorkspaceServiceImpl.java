package com.campus.contest.module.team.service.impl;

import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.team.mapper.TeacherWorkEditionMapper;
import com.campus.contest.module.team.mapper.TeacherWorkEditionMapper.TeacherWorkEditionRow;
import com.campus.contest.module.team.service.TeacherWorkspaceService;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.vo.TeacherWorkEditionItemVO;
import com.campus.contest.module.team.vo.TeacherWorkEditionListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 教师个人工作台服务实现。
 *
 * <p>通过 {@link TeamAuthorizationService} 获取当前教师 ID，调用 {@code TeacherWorkEditionMapper}
 * 聚合待审批与已指导队伍数量，并转换为教师工作台届次列表。</p>
 */
@Service
@RequiredArgsConstructor
public class TeacherWorkspaceServiceImpl implements TeacherWorkspaceService {

    private final TeacherWorkEditionMapper teacherWorkEditionMapper;
    private final TeamAuthorizationService authorizationService;

    @Override
    public TeacherWorkEditionListVO workEditions() {
        Long teacherId = authorizationService.currentUserId();
        List<TeacherWorkEditionItemVO> items = teacherWorkEditionMapper
                .selectByTeacherId(teacherId)
                .stream()
                .map(this::toVO)
                .toList();
        return new TeacherWorkEditionListVO(items, items.size());
    }

    private TeacherWorkEditionItemVO toVO(TeacherWorkEditionRow row) {
        return new TeacherWorkEditionItemVO(
                String.valueOf(row.contestId()),
                row.contestName(),
                String.valueOf(row.editionId()),
                row.editionName(),
                row.year() == null ? 0 : row.year(),
                EditionStatus.fromDatabaseValue(row.editionStatus()).name(),
                row.pendingApprovalCount() == null ? 0 : row.pendingApprovalCount(),
                row.guidedTeamCount() == null ? 0 : row.guidedTeamCount()
        );
    }
}

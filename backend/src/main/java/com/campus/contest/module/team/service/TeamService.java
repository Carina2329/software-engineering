package com.campus.contest.module.team.service;

import com.campus.contest.module.team.dto.TeamApprovalRequest;
import com.campus.contest.module.team.dto.AvailableTeacherQuery;
import com.campus.contest.module.team.dto.TeamCreateRequest;
import com.campus.contest.module.team.dto.TeamPageQuery;
import com.campus.contest.module.team.dto.TeamRegistrationSubmitRequest;
import com.campus.contest.module.team.dto.TeamUpdateRequest;
import com.campus.contest.module.team.vo.TeamApprovalVO;
import com.campus.contest.module.team.vo.AvailableTeacherPageVO;
import com.campus.contest.module.team.vo.TeamCreateVO;
import com.campus.contest.module.team.vo.TeamDetailVO;
import com.campus.contest.module.team.vo.TeamMemberVO;
import com.campus.contest.module.team.vo.TeamPageVO;
import com.campus.contest.module.team.vo.TeamRegistrationSubmitVO;
import com.campus.contest.module.team.vo.TeamRegistrationWithdrawVO;
import com.campus.contest.module.team.vo.TeamVersionVO;

import java.util.List;

/**
 * 队伍与报名审批服务接口。
 *
 * <p>覆盖队伍分页、可用/审批教师查询、创建/详情/更新、成员移除、报名提交/撤回以及教师确认
 * 和管理员终审；实现层负责权限范围、幂等、乐观锁、名额和状态机。</p>
 */
public interface TeamService {

    TeamPageVO list(Long editionId, TeamPageQuery query);

    AvailableTeacherPageVO availableTeachers(Long editionId, AvailableTeacherQuery query);

    AvailableTeacherPageVO approvalTeachers(Long editionId, AvailableTeacherQuery query);

    TeamCreateVO create(Long editionId, TeamCreateRequest request, String idempotencyKey);

    TeamDetailVO detail(Long teamId);

    TeamVersionVO update(Long teamId, TeamUpdateRequest request, String idempotencyKey);

    List<TeamMemberVO> members(Long teamId);

    void removeMember(Long teamId, Long memberId, Integer version, String idempotencyKey);

    TeamRegistrationSubmitVO submitRegistration(
            Long teamId,
            TeamRegistrationSubmitRequest request,
            String idempotencyKey
    );

    TeamApprovalVO approveRegistration(
            Long teamId,
            TeamApprovalRequest request,
            String idempotencyKey
    );

    TeamRegistrationWithdrawVO withdrawRegistration(
            Long teamId,
            Integer version,
            String idempotencyKey
    );
}

package com.campus.contest.module.ai.tool;

import com.campus.contest.common.BizException;
import com.campus.contest.module.team.service.TeamService;
import com.campus.contest.module.team.vo.TeamDetailVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 当前用户在指定届次的队伍与报名轮次状态。只返回数量、状态与驳回原因，
 * 不返回成员姓名、学号等个人信息。
 */
@Component
@RequiredArgsConstructor
public class GetMyTeamStatusTool implements AiTool {

    private final CurrentUserProvider currentUserProvider;
    private final AiTeamResolver teamResolver;
    private final TeamService teamService;

    @Override
    public String name() {
        return "getMyTeamStatus";
    }

    @Override
    public ToolResult execute(ToolRequest request) {
        if (request.editionId() == null) {
            throw new IllegalArgumentException("getMyTeamStatus 需要 editionId");
        }
        Long userId = currentUserProvider.requireUserId();
        Map<String, Object> facts = new LinkedHashMap<>();
        AiTeamResolver.Resolution resolution = teamResolver.resolve(
                userId,
                request.editionId(),
                request.teamId()
        );
        if (resolution.status() != AiTeamResolver.Status.FOUND) {
            facts.put("team_status", resolution.status().name());
            facts.put("team_message", resolution.message());
            return new ToolResult(name(), facts);
        }
        try {
            TeamDetailVO detail = teamService.detail(resolution.team().getId());
            facts.put("team_status", "FOUND");
            facts.put("team_id", detail.id());
            facts.put("edition_id", detail.editionId());
            facts.put("team_name", detail.teamName());
            facts.put("team_state", detail.status());
            facts.put("member_count", detail.memberCount());
            facts.put("registration_status", detail.currentRegistrationStatus());
            facts.put("registration_round_version", detail.currentRegistrationVersion());
            facts.put("reject_stage", detail.currentRejectStage());
            facts.put("reject_reason", detail.currentRejectReason());
            facts.put("teacher_applied_id", detail.currentTeacherId());
            facts.put("teacher_confirmation_status", detail.currentTeacherApplicationStatus());
            facts.put("track_id", detail.currentTrackId());
            facts.put("track_name", detail.currentTrackName());
            facts.put("can_register", detail.canRegister());
            facts.put("register_state", detail.registerState());
            facts.put("register_reason", detail.registerReason());
            return new ToolResult(name(), facts);
        } catch (BizException exception) {
            facts.put("team_status", "FORBIDDEN");
            facts.put("team_message", "无权查看该队伍");
            return new ToolResult(name(), facts);
        }
    }
}

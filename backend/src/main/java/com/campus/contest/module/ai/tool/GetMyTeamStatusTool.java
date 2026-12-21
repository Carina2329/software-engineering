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

    /** 工具名固定为 getMyTeamStatus，供注册表分发与模型 tools 定义引用。 */
    @Override
    public String name() {
        // 返回固定工具名 getMyTeamStatus。
        return "getMyTeamStatus";
    }

    /**
     * 查询当前用户在指定届次的队伍与报名状态。
     *
     * <p>步骤：editionId 缺失直接抛 {@link IllegalArgumentException}；从认证上下文
     * 取当前用户并解析目标队伍；解析未命中时只返回解析状态名与提示信息，不查询详情；
     * 命中后调用 {@link TeamService#detail} 获取详情（内部再次做归属校验），把队伍
     * 状态、成员数量、报名状态、驳回阶段与原因、指导教师确认状态、赛道及资格状态
     * 等写入 facts。详情查询抛业务异常（通常为无权查看）时降级为 FORBIDDEN 状态与
     * 固定提示，不向上抛出。</p>
     */
    @Override
    public ToolResult execute(ToolRequest request) {
        // editionId 缺失时无法查询队伍状态，直接抛参数异常。
        if (request.editionId() == null) {
            throw new IllegalArgumentException("getMyTeamStatus 需要 editionId");
        }
        // 从认证上下文取当前用户 ID。
        Long userId = currentUserProvider.requireUserId();
        // 创建有序 facts 映射承载队伍状态结果。
        Map<String, Object> facts = new LinkedHashMap<>();
        // 解析当前用户在该届次的唯一目标队伍。
        AiTeamResolver.Resolution resolution = teamResolver.resolve(
                userId,
                request.editionId(),
                request.teamId()
        );
        // 解析未命中唯一队伍时只返回解析状态与提示，不查询详情。
        if (resolution.status() != AiTeamResolver.Status.FOUND) {
            // 解析失败只透出状态与提示，避免猜测队伍或泄露他人队伍信息。
            facts.put("team_status", resolution.status().name());
            // 写入解析失败的中文提示。
            facts.put("team_message", resolution.message());
            // 返回失败状态结果。
            return new ToolResult(name(), facts);
        }
        // 命中队伍后查询详情，业务异常按无权查看降级。
        try {
            // 调用队伍服务查询详情，内部会再次做归属校验。
            TeamDetailVO detail = teamService.detail(resolution.team().getId());
            // 详情查询成功：输出队伍状态、报名轮次、驳回信息与当前资格判定结果。
            facts.put("team_status", "FOUND");
            // 写入队伍 ID。
            facts.put("team_id", detail.id());
            // 写入所属届次 ID。
            facts.put("edition_id", detail.editionId());
            // 写入队伍名称。
            facts.put("team_name", detail.teamName());
            // 写入队伍状态。
            facts.put("team_state", detail.status());
            // 写入队伍成员数量。
            facts.put("member_count", detail.memberCount());
            // 写入当前报名状态。
            facts.put("registration_status", detail.currentRegistrationStatus());
            // 写入当前报名轮次版本号。
            facts.put("registration_round_version", detail.currentRegistrationVersion());
            // 写入当前驳回阶段。
            facts.put("reject_stage", detail.currentRejectStage());
            // 写入当前驳回原因。
            facts.put("reject_reason", detail.currentRejectReason());
            // 写入当前指导教师申请 ID。
            facts.put("teacher_applied_id", detail.currentTeacherId());
            // 写入指导教师确认状态。
            facts.put("teacher_confirmation_status", detail.currentTeacherApplicationStatus());
            // 写入当前报名赛道 ID。
            facts.put("track_id", detail.currentTrackId());
            // 写入当前报名赛道名称。
            facts.put("track_name", detail.currentTrackName());
            // 写入当前是否可报名。
            facts.put("can_register", detail.canRegister());
            // 写入当前报名状态枚举码。
            facts.put("register_state", detail.registerState());
            // 写入当前报名原因说明。
            facts.put("register_reason", detail.registerReason());
            // 返回完整队伍状态结果。
            return new ToolResult(name(), facts);
        } catch (BizException exception) {
            // 业务异常统一按无权查看降级处理，不向模型暴露异常细节。
            facts.put("team_status", "FORBIDDEN");
            // 写入固定的无权查看提示。
            facts.put("team_message", "无权查看该队伍");
            // 返回降级后的结果。
            return new ToolResult(name(), facts);
        }
    }
}

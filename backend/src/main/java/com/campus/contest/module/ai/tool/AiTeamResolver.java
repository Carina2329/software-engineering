package com.campus.contest.module.ai.tool;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.module.team.entity.TeamDO;
import com.campus.contest.module.team.entity.TeamMemberDO;
import com.campus.contest.module.team.mapper.TeamMapper;
import com.campus.contest.module.team.mapper.TeamMemberMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 用户与届次的队伍解析。带 teamId 时校验归属；不带时按“队长优先、成员其次”
 * 解析，解析不到或多支都返回明确状态，不猜测。
 */
@Component
@RequiredArgsConstructor
public class AiTeamResolver {

    private final TeamMapper teamMapper;
    private final TeamMemberMapper memberMapper;

    /**
     * 解析当前用户在指定届次下的唯一目标队伍。
     *
     * <p>带 {@code teamId} 时按显式指定处理：先校验队伍存在且属于该届次，不存在或
     * 跨届返回 NOT_FOUND；再校验当前用户对该队伍有访问权（队长、指导教师或有效成员），
     * 无权限返回 FORBIDDEN；校验通过返回 FOUND。归属校验失败时不区分“不存在”与
     * “不属于该届次”，也不返回队伍对象，避免越权读取。</p>
     *
     * <p>不带 {@code teamId} 时按“队长优先、成员其次”推断：先查该届次下由该用户
     * 担任队长的队伍，恰好一支即返回 FOUND，多支返回 AMBIGUOUS 并提示指定 teamId；
     * 无队长队伍时再查状态为 1 的有效成员关系，去重后取队伍，恰好一支返回 FOUND，
     * 无任何队伍返回 NOT_FOUND，多支同样返回 AMBIGUOUS。任何歧义场景都不猜测，
     * 交由调用方把状态与提示传给用户。</p>
     */
    public Resolution resolve(Long userId, Long editionId, Long teamId) {
        // 带显式 teamId 时按指定队伍校验，不做推断。
        if (teamId != null) {
            // 按主键查询指定队伍。
            TeamDO team = teamMapper.selectById(teamId);
            // 显式指定 teamId 时先校验队伍存在且归属当前届次，防止跨届越权查询。
            if (team == null || !Objects.equals(team.getEditionId(), editionId)) {
                return new Resolution(Status.NOT_FOUND, null, "队伍不存在或不属于该届次");
            }
            // 再校验当前用户与该队伍的关系，队长/指导教师/有效成员才允许访问。
            if (!canAccess(userId, team)) {
                return new Resolution(Status.FORBIDDEN, null, "无权访问该队伍");
            }
            // 归属与权限都通过，返回命中的队伍。
            return new Resolution(Status.FOUND, team, null);
        }
        // 未指定 teamId：先按队长身份查找，队长身份优先于普通成员身份。
        List<TeamDO> leading = teamMapper.selectList(Wrappers.<TeamDO>lambdaQuery()
                .eq(TeamDO::getEditionId, editionId)
                .eq(TeamDO::getLeaderId, userId));
        // 恰好一支队长队伍时直接命中。
        if (leading.size() == 1) {
            return new Resolution(Status.FOUND, leading.get(0), null);
        }
        // 多支队长队伍时无法唯一确定，要求调用方指定 teamId。
        if (leading.size() > 1) {
            return new Resolution(Status.AMBIGUOUS, null, "你在该届次有多支队伍，请指定 teamId");
        }
        // 不是队长时，再按状态为 1 的有效成员关系查找所属队伍。
        List<TeamMemberDO> memberships = memberMapper.selectList(Wrappers.<TeamMemberDO>lambdaQuery()
                .eq(TeamMemberDO::getEditionId, editionId)
                .eq(TeamMemberDO::getUserId, userId)
                .eq(TeamMemberDO::getStatus, 1));
        // 从成员关系中提取非空、去重后的队伍 ID 列表。
        List<Long> teamIds = memberships.stream()
                .map(TeamMemberDO::getTeamId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        // 没有任何有效成员关系说明尚未加入队伍。
        if (teamIds.isEmpty()) {
            return new Resolution(Status.NOT_FOUND, null, "尚未在该届次创建或加入队伍");
        }
        // 按队伍 ID 批量查询队伍信息。
        List<TeamDO> teams = teamMapper.selectBatchIds(teamIds);
        // 恰好一支队伍时视为唯一目标队伍。
        if (teams.size() == 1) {
            return new Resolution(Status.FOUND, teams.get(0), null);
        }
        // 多支队伍时存在歧义，要求调用方指定 teamId。
        return new Resolution(Status.AMBIGUOUS, null, "你在该届次存在多支队伍，请指定 teamId");
    }

    /**
     * 判断用户是否可访问指定队伍：队长或指导教师直接放行，否则必须是该队伍
     * 状态为 1 的有效成员，已退出或未生效的成员关系不算。
     */
    private boolean canAccess(Long userId, TeamDO team) {
        // 当前用户是队长或指导教师时直接放行。
        if (Objects.equals(team.getLeaderId(), userId) || Objects.equals(team.getTeacherId(), userId)) {
            return true;
        }
        // 其余情况必须是该队伍状态为 1 的有效成员。
        return memberMapper.selectCount(Wrappers.<TeamMemberDO>lambdaQuery()
                .eq(TeamMemberDO::getTeamId, team.getId())
                .eq(TeamMemberDO::getUserId, userId)
                .eq(TeamMemberDO::getStatus, 1)) > 0;
    }

    /** 队伍解析结果状态：找到唯一队伍、未找到、存在多支需指定、无权限访问。 */
    public enum Status {
        FOUND,
        NOT_FOUND,
        AMBIGUOUS,
        FORBIDDEN
    }

    /**
     * 队伍解析结果。
     *
     * @param status  解析状态
     * @param team    仅在 FOUND 时返回命中的队伍，其余状态为 null
     * @param message 非 FOUND 状态下的中文提示，FOUND 时为 null
     */
    public record Resolution(Status status, TeamDO team, String message) {
    }
}

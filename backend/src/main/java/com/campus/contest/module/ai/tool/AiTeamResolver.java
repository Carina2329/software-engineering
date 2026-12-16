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

    public Resolution resolve(Long userId, Long editionId, Long teamId) {
        if (teamId != null) {
            TeamDO team = teamMapper.selectById(teamId);
            if (team == null || !Objects.equals(team.getEditionId(), editionId)) {
                return new Resolution(Status.NOT_FOUND, null, "队伍不存在或不属于该届次");
            }
            if (!canAccess(userId, team)) {
                return new Resolution(Status.FORBIDDEN, null, "无权访问该队伍");
            }
            return new Resolution(Status.FOUND, team, null);
        }
        List<TeamDO> leading = teamMapper.selectList(Wrappers.<TeamDO>lambdaQuery()
                .eq(TeamDO::getEditionId, editionId)
                .eq(TeamDO::getLeaderId, userId));
        if (leading.size() == 1) {
            return new Resolution(Status.FOUND, leading.get(0), null);
        }
        if (leading.size() > 1) {
            return new Resolution(Status.AMBIGUOUS, null, "你在该届次有多支队伍，请指定 teamId");
        }
        List<TeamMemberDO> memberships = memberMapper.selectList(Wrappers.<TeamMemberDO>lambdaQuery()
                .eq(TeamMemberDO::getEditionId, editionId)
                .eq(TeamMemberDO::getUserId, userId)
                .eq(TeamMemberDO::getStatus, 1));
        List<Long> teamIds = memberships.stream()
                .map(TeamMemberDO::getTeamId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (teamIds.isEmpty()) {
            return new Resolution(Status.NOT_FOUND, null, "尚未在该届次创建或加入队伍");
        }
        List<TeamDO> teams = teamMapper.selectBatchIds(teamIds);
        if (teams.size() == 1) {
            return new Resolution(Status.FOUND, teams.get(0), null);
        }
        return new Resolution(Status.AMBIGUOUS, null, "你在该届次存在多支队伍，请指定 teamId");
    }

    private boolean canAccess(Long userId, TeamDO team) {
        if (Objects.equals(team.getLeaderId(), userId) || Objects.equals(team.getTeacherId(), userId)) {
            return true;
        }
        return memberMapper.selectCount(Wrappers.<TeamMemberDO>lambdaQuery()
                .eq(TeamMemberDO::getTeamId, team.getId())
                .eq(TeamMemberDO::getUserId, userId)
                .eq(TeamMemberDO::getStatus, 1)) > 0;
    }

    public enum Status {
        FOUND,
        NOT_FOUND,
        AMBIGUOUS,
        FORBIDDEN
    }

    public record Resolution(Status status, TeamDO team, String message) {
    }
}

package com.campus.contest.module.ai.tool;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.entity.ContestMilestoneDO;
import com.campus.contest.module.contest.entity.ContestTrackDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestMilestoneMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.module.contest.vo.EditionDetailVO;
import com.campus.contest.module.contest.vo.EditionSchoolQuotaVO;
import com.campus.contest.module.ai.service.EligibilityVerdictBuilder;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.work.service.EditionWorkPolicyService;
import com.campus.contest.module.work.vo.EditionWorkMaterialVO;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 届次规则速查：状态、赛程、人数、教师上限、赛道、本校名额、材料要求。
 * 名额按学校裁剪：学生/教师只看本校，管理员按数据范围。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GetEditionBriefTool implements AiTool {

    private final EditionService editionService;
    private final EditionWorkPolicyService workPolicyService;
    private final ContestAuthorizationService authorizationService;
    private final ContestEditionMapper editionMapper;
    private final ContestMilestoneMapper milestoneMapper;
    private final ContestTrackMapper trackMapper;
    private final SysUserMapper userMapper;
    private final CurrentUserProvider currentUserProvider;

    @Override
    public String name() {
        return "getEditionBrief";
    }

    @Override
    public Map<String, Object> modelDefinition() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", Map.of(
                "editionId", Map.of(
                        "type", "integer",
                        "description", "当前比赛届次 ID，必须等于对话上下文届次"
                )
        ));
        parameters.put("required", List.of("editionId"));
        parameters.put("additionalProperties", false);

        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name());
        function.put("description", "只读查询指定比赛届次的规则速查信息：状态、赛程、人数、教师上限、赛道、本校名额、材料要求。");
        function.put("parameters", parameters);

        Map<String, Object> definition = new LinkedHashMap<>();
        definition.put("type", "function");
        definition.put("function", function);
        return definition;
    }

    @Override
    public ToolResult execute(ToolRequest request) {
        if (request.editionId() == null) {
            throw new IllegalArgumentException("getEditionBrief 需要 editionId");
        }
        EditionDetailVO detail = editionService.get(request.editionId());
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("edition_id", detail.id());
        facts.put("contest_id", detail.contestId());
        facts.put("edition_name", detail.editionName());
        facts.put("year", detail.year());
        facts.put("edition_status", detail.status());
        facts.put("level", detail.level());
        facts.put("visibility", detail.visibility());
        facts.put("entry_mode", detail.entryMode());
        facts.put("cross_school_team_allowed", detail.crossSchoolTeamAllowed());
        facts.put("register_deadline", detail.registerDeadline() == null ? null : detail.registerDeadline().toString());
        facts.put("work_deadline", detail.workDeadline() == null ? null : detail.workDeadline().toString());
        facts.put("review_start", detail.reviewStart() == null ? null : detail.reviewStart().toString());
        facts.put("publish_start", detail.publishStart() == null ? null : detail.publishStart().toString());
        facts.put("publish_end", detail.publishEnd() == null ? null : detail.publishEnd().toString());
        facts.put("registration_open", detail.registrationOpen());
        facts.put("submission_open", detail.submissionOpen());
        facts.put("read_only", detail.readOnly());
        facts.put("min_team_size", detail.minTeamSize());
        facts.put("max_team_size", detail.maxTeamSize());
        facts.put("team_size_mode", detail.teamSizeMode());
        facts.put("max_teams_per_teacher", detail.maxTeamsPerTeacher());

        facts.put("milestones", milestones(request.editionId()));
        facts.put("tracks", tracks(request.editionId()));
        facts.put("materials", materials(request.editionId()));
        boolean scopedManager = hasEditionManageScope(request.editionId());
        facts.put("my_school_quota", mySchoolQuota(detail, scopedManager));
        if (scopedManager) {
            facts.put("school_quotas", safeQuotas(detail).stream().map(this::quotaMap).toList());
        }
        return new ToolResult(name(), facts);
    }

    /**
     * 全部学校名额只对有该届次管理范围的管理员返回；无范围的管理员按普通用户视角处理。
     */
    private boolean hasEditionManageScope(Long editionId) {
        if (!authorizationService.canManage() || editionId == null) {
            return false;
        }
        try {
            ContestEditionDO edition = editionMapper.selectById(editionId);
            if (edition == null) {
                return false;
            }
            authorizationService.requireContestEventManageable(edition);
            return true;
        } catch (Exception exception) {
            log.warn("edition manage scope check failed: {}", exception.getClass().getSimpleName());
            return false;
        }
    }

    private List<Map<String, Object>> milestones(Long editionId) {
        List<ContestMilestoneDO> rows = milestoneMapper.selectList(
                Wrappers.<ContestMilestoneDO>lambdaQuery()
                        .eq(ContestMilestoneDO::getEditionId, editionId)
                        .eq(ContestMilestoneDO::getEnabled, 1)
                        .orderByAsc(ContestMilestoneDO::getStartTime)
                        .orderByAsc(ContestMilestoneDO::getId)
        );
        List<Map<String, Object>> result = new ArrayList<>();
        for (ContestMilestoneDO row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("node_type", row.getNodeType());
            item.put("node_name", row.getNodeName());
            item.put("start_time", row.getStartTime() == null ? null : row.getStartTime().toString());
            item.put("end_time", row.getEndTime() == null ? null : row.getEndTime().toString());
            result.add(item);
        }
        return result;
    }

    private List<Map<String, Object>> tracks(Long editionId) {
        List<ContestTrackDO> rows = trackMapper.selectVisibleByEdition(editionId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (ContestTrackDO row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("track_id", row.getId());
            item.put("track_name", row.getTrackName());
            item.put("track_description", row.getTrackDescription());
            item.put("topic_mode", row.getTopicMode());
            item.put("single_topic_title", row.getSingleTopicTitle());
            item.put("max_teams", row.getMaxTeams());
            item.put("occupied_count", row.getOccupiedCount());
            result.add(item);
        }
        return result;
    }

    private List<Map<String, Object>> materials(Long editionId) {
        EditionWorkPolicyVO policy;
        try {
            policy = workPolicyService.getStudentPolicy(editionId);
        } catch (Exception exception) {
            // 查询失败必须进入工具错误分支，不能伪装成“没有材料要求”。
            throw new IllegalStateException("材料要求查询失败", exception);
        }
        if (policy == null || policy.materials() == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (EditionWorkMaterialVO material : policy.materials()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("material_name", material.materialName());
            item.put("material_type", material.materialType());
            item.put("material_mode", material.materialMode());
            item.put("allowed_extensions", material.allowedExtensions());
            item.put("max_file_size_bytes", material.maxFileSizeBytes());
            item.put("max_length", material.maxLength());
            result.add(item);
        }
        return result;
    }

    private Map<String, Object> mySchoolQuota(EditionDetailVO detail, boolean scopedManager) {
        Long userId = currentUserProvider.requireUserId();
        SysUserDO viewer = userMapper.selectById(userId);
        Map<String, Object> quota = new LinkedHashMap<>();
        if (scopedManager) {
            quota.put("scope", "MANAGER");
            quota.put("records", safeQuotas(detail).stream().map(this::quotaMap).toList());
            return quota;
        }
        boolean verifiedSchool = viewer != null
                && viewer.getSchoolId() != null
                && "VERIFIED".equalsIgnoreCase(viewer.getSchoolVerificationStatus());
        if (!verifiedSchool) {
            quota.put("status", "NO_VERIFIED_SCHOOL");
            return quota;
        }
        String schoolId = String.valueOf(viewer.getSchoolId());
        EditionSchoolQuotaVO mine = safeQuotas(detail).stream()
                .filter(item -> schoolId.equals(item.schoolId()))
                .findFirst()
                .orElse(null);
        quota.put("school_id", schoolId);
        if (mine == null || mine.maxTeams() == null) {
            quota.put("status", "UNLIMITED");
            return quota;
        }
        int remaining = Math.max(0, mine.maxTeams() - mine.usedTeams());
        quota.put("status", "LIMITED");
        quota.put("max_teams", mine.maxTeams());
        quota.put("used_teams", mine.usedTeams());
        quota.put("remaining_teams", remaining);
        return quota;
    }

    private List<EditionSchoolQuotaVO> safeQuotas(EditionDetailVO detail) {
        return detail.schoolQuotas() == null ? List.of() : detail.schoolQuotas();
    }

    private Map<String, Object> quotaMap(EditionSchoolQuotaVO quota) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("school_id", quota.schoolId());
        item.put("max_teams", quota.maxTeams());
        item.put("used_teams", quota.usedTeams());
        item.put("remaining_teams", quota.maxTeams() == null
                ? null
                : Math.max(0, quota.maxTeams() - quota.usedTeams()));
        return item;
    }
}

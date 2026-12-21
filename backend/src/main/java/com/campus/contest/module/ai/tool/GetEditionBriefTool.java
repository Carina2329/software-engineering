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
import com.campus.contest.ai.support.UserTimeText;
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

    /** 工具名固定为 getEditionBrief，供注册表分发与模型 tools 定义引用。 */
    @Override
    public String name() {
        // 返回固定工具名 getEditionBrief。
        return "getEditionBrief";
    }

    /**
     * 向模型暴露 OpenAI tools 格式的只读工具定义。
     *
     * <p>这是当前工具集中唯一向模型暴露 tools 定义的工具：schema 只接受必填的整数
     * editionId，且要求必须等于对话上下文届次，不允许附加额外字段；工具本身仍会在
     * 服务端重新校验可见性与权限，不依赖模型传入的身份信息。</p>
     */
    @Override
    public Map<String, Object> modelDefinition() {
        // 构造 JSON Schema 的 parameters 对象。
        Map<String, Object> parameters = new LinkedHashMap<>();
        // 声明参数类型为对象。
        parameters.put("type", "object");
        // 定义唯一属性 editionId 为整数并说明必须等于上下文届次。
        parameters.put("properties", Map.of(
                "editionId", Map.of(
                        "type", "integer",
                        "description", "当前比赛届次 ID，必须等于对话上下文届次"
                )
        ));
        // 声明 editionId 为必填字段。
        parameters.put("required", List.of("editionId"));
        // 禁止传入额外未声明字段。
        parameters.put("additionalProperties", false);

        // 构造 function 定义对象。
        Map<String, Object> function = new LinkedHashMap<>();
        // 写入工具名称。
        function.put("name", name());
        // 写入工具用途描述供模型理解。
        function.put("description", "只读查询指定比赛届次的规则速查信息：状态、赛程、人数、教师上限、赛道、本校名额、材料要求。");
        // 挂载参数 schema。
        function.put("parameters", parameters);

        // 构造 OpenAI tools 外层定义对象。
        Map<String, Object> definition = new LinkedHashMap<>();
        // 声明类型为 function。
        definition.put("type", "function");
        // 挂载 function 定义。
        definition.put("function", function);
        // 返回完整工具定义。
        return definition;
    }

    /**
     * 汇总指定届次的规则速查信息并返回事实键值。
     *
     * <p>步骤：校验 editionId 必填，缺失抛 {@link IllegalArgumentException}；通过
     * {@link EditionService#get} 读取届次详情（内部完成可见性与权限校验）；把状态、
     * 时间（统一转为北京时间可读文本）、人数、教师上限等基础字段写入 facts；再追加
     * 赛程节点、可见赛道与作品材料要求；最后按调用者是否为该届次有管理范围的管理员
     * 决定返回本校名额还是全部学校名额。</p>
     *
     * <p>失败语义：材料要求查询失败时直接抛出 {@link IllegalStateException}，让上层
     * 走工具错误分支，而不是把失败伪装成“没有材料要求”；赛程/赛道/名额等其余子查询
     * 的异常语义由其自身方法决定。</p>
     */
    @Override
    public ToolResult execute(ToolRequest request) {
        // editionId 缺失时无法查询，直接抛参数异常。
        if (request.editionId() == null) {
            throw new IllegalArgumentException("getEditionBrief 需要 editionId");
        }
        // 读取届次详情，内部完成可见性与权限校验。
        EditionDetailVO detail = editionService.get(request.editionId());
        // 创建有序 facts 映射承载规则速查结果。
        Map<String, Object> facts = new LinkedHashMap<>();
        // 基础字段：届次标识、状态、级别、可见范围与报名入口模式。
        facts.put("edition_id", detail.id());
        // 写入所属竞赛系列 ID。
        facts.put("contest_id", detail.contestId());
        // 写入届次名称。
        facts.put("edition_name", detail.editionName());
        // 写入举办年份。
        facts.put("year", detail.year());
        // 写入届次状态码。
        facts.put("edition_status", detail.status());
        // 写入竞赛级别。
        facts.put("level", detail.level());
        // 写入可见范围。
        facts.put("visibility", detail.visibility());
        // 写入报名入口模式。
        facts.put("entry_mode", detail.entryMode());
        // 写入是否允许跨校组队。
        facts.put("cross_school_team_allowed", detail.crossSchoolTeamAllowed());
        // 写入报名截止时间，转为北京时间可读文本。
        facts.put("register_deadline", UserTimeText.readable(detail.registerDeadline()));
        // 写入作品提交截止时间，转为北京时间可读文本。
        facts.put("work_deadline", UserTimeText.readable(detail.workDeadline()));
        // 写入评审开始时间，转为北京时间可读文本。
        facts.put("review_start", UserTimeText.readable(detail.reviewStart()));
        // 写入成绩公示开始时间，转为北京时间可读文本。
        facts.put("publish_start", UserTimeText.readable(detail.publishStart()));
        // 写入成绩公示结束时间，转为北京时间可读文本。
        facts.put("publish_end", UserTimeText.readable(detail.publishEnd()));
        // 时间统一按北京时间展示，模型直接引用即可，不需要自行换算或补时区。
        facts.put("time_note", "以上时间均为北京时间（UTC+8），格式为 年/月/日 时:分。");
        // 写入当前是否处于开放报名状态。
        facts.put("registration_open", detail.registrationOpen());
        // 写入当前是否处于作品提交开放状态。
        facts.put("submission_open", detail.submissionOpen());
        // 写入届次是否只读（归档状态）。
        facts.put("read_only", detail.readOnly());
        // 写入最少队伍人数。
        facts.put("min_team_size", detail.minTeamSize());
        // 写入最多队伍人数。
        facts.put("max_team_size", detail.maxTeamSize());
        // 写入队伍人数模式（固定或范围）。
        facts.put("team_size_mode", detail.teamSizeMode());
        // 写入每位指导教师最多指导队伍数。
        facts.put("max_teams_per_teacher", detail.maxTeamsPerTeacher());

        // 子查询：赛程节点、可见赛道、作品材料要求。
        // 写入该届次已启用的赛程节点列表。
        facts.put("milestones", milestones(request.editionId()));
        // 写入对当前用户可见的赛道列表。
        facts.put("tracks", tracks(request.editionId()));
        // 写入面向学生的作品材料要求列表。
        facts.put("materials", materials(request.editionId()));
        // 名额可见性：先判定当前用户是否具备该届次的管理范围，再决定返回口径。
        boolean scopedManager = hasEditionManageScope(request.editionId());
        // 写入按当前用户视角整理的本校名额信息。
        facts.put("my_school_quota", mySchoolQuota(detail, scopedManager));
        // 管理员视角才返回全部学校名额明细。
        if (scopedManager) {
            // 仅对确有该届次管理范围的管理员返回全部学校名额明细。
            facts.put("school_quotas", safeQuotas(detail).stream().map(this::quotaMap).toList());
        }
        // 返回本工具的 facts 结果。
        return new ToolResult(name(), facts);
    }

    /**
     * 全部学校名额只对有该届次管理范围的管理员返回；无范围的管理员按普通用户视角处理。
     */
    private boolean hasEditionManageScope(Long editionId) {
        // 无全局管理权限或届次 ID 为空时直接判定无管理范围。
        if (!authorizationService.canManage() || editionId == null) {
            return false;
        }
        // 查询届次并校验当前用户是否可管理该届次，异常时按无权限处理。
        try {
            // 按主键查询届次记录。
            ContestEditionDO edition = editionMapper.selectById(editionId);
            // 届次不存在时判定无管理范围。
            if (edition == null) {
                return false;
            }
            // 校验当前用户对该届次拥有管理范围，无权限会抛异常。
            authorizationService.requireContestEventManageable(edition);
            // 校验通过，说明是具备管理范围的管理员。
            return true;
        } catch (Exception exception) {
            // 校验失败只记录异常类型，不暴露细节，并判定无管理范围。
            log.warn("edition manage scope check failed: {}", exception.getClass().getSimpleName());
            // 异常场景按普通用户视角处理。
            return false;
        }
    }

    /** 查询该届次已启用的赛程节点，按开始时间与主键升序返回时间均转为可读文本的列表。 */
    private List<Map<String, Object>> milestones(Long editionId) {
        // 查询该届次已启用的赛程节点，按开始时间与主键升序排列。
        List<ContestMilestoneDO> rows = milestoneMapper.selectList(
                Wrappers.<ContestMilestoneDO>lambdaQuery()
                        .eq(ContestMilestoneDO::getEditionId, editionId)
                        .eq(ContestMilestoneDO::getEnabled, 1)
                        .orderByAsc(ContestMilestoneDO::getStartTime)
                        .orderByAsc(ContestMilestoneDO::getId)
        );
        // 准备收集整理后的赛程节点映射列表。
        List<Map<String, Object>> result = new ArrayList<>();
        // 逐条把赛程节点转换为对外事实映射。
        for (ContestMilestoneDO row : rows) {
            // 创建单条赛程节点的有序映射。
            Map<String, Object> item = new LinkedHashMap<>();
            // 写入节点类型。
            item.put("node_type", row.getNodeType());
            // 写入节点名称。
            item.put("node_name", row.getNodeName());
            // 写入开始时间，转为可读文本。
            item.put("start_time", UserTimeText.readable(row.getStartTime()));
            // 写入结束时间，转为可读文本。
            item.put("end_time", UserTimeText.readable(row.getEndTime()));
            // 加入结果列表。
            result.add(item);
        }
        // 返回赛程节点列表。
        return result;
    }

    /** 查询该届次对当前用户可见的赛道，返回名称、选题模式、单赛题标题与名额占用情况。 */
    private List<Map<String, Object>> tracks(Long editionId) {
        // 查询该届次对当前用户可见的赛道列表。
        List<ContestTrackDO> rows = trackMapper.selectVisibleByEdition(editionId);
        // 准备收集整理后的赛道映射列表。
        List<Map<String, Object>> result = new ArrayList<>();
        // 逐条把赛道转换为对外事实映射。
        for (ContestTrackDO row : rows) {
            // 创建单条赛道的有序映射。
            Map<String, Object> item = new LinkedHashMap<>();
            // 写入赛道 ID。
            item.put("track_id", row.getId());
            // 写入赛道名称。
            item.put("track_name", row.getTrackName());
            // 写入赛道描述。
            item.put("track_description", row.getTrackDescription());
            // 写入选题模式。
            item.put("topic_mode", row.getTopicMode());
            // 写入单赛题标题（仅单赛题模式有值）。
            item.put("single_topic_title", row.getSingleTopicTitle());
            // 写入赛道队伍名额上限。
            item.put("max_teams", row.getMaxTeams());
            // 写入名额已占用数量。
            item.put("occupied_count", row.getOccupiedCount());
            // 加入结果列表。
            result.add(item);
        }
        // 返回赛道列表。
        return result;
    }

    /**
     * 查询该届次面向学生的作品材料配置并整理为列表。
     *
     * <p>策略为空或未配置材料时返回空列表，表示确实没有材料要求；查询本身抛异常时
     * 包装为 {@link IllegalStateException} 向上抛出，确保上层能区分“查询失败”和
     * “无材料要求”，不把失败静默降级成空结果。</p>
     */
    private List<Map<String, Object>> materials(Long editionId) {
        // 声明学生视角的作品材料策略对象。
        EditionWorkPolicyVO policy;
        // 查询该届次面向学生的作品材料配置，失败时包装为工具错误。
        try {
            // 调用作品策略服务读取学生视角配置。
            policy = workPolicyService.getStudentPolicy(editionId);
        } catch (Exception exception) {
            // 查询失败必须进入工具错误分支，不能伪装成“没有材料要求”。
            throw new IllegalStateException("材料要求查询失败", exception);
        }
        // 策略为空或未配置材料时返回空列表。
        if (policy == null || policy.materials() == null) {
            return List.of();
        }
        // 准备收集整理后的材料映射列表。
        List<Map<String, Object>> result = new ArrayList<>();
        // 逐条把材料配置转换为对外事实映射。
        for (EditionWorkMaterialVO material : policy.materials()) {
            // 创建单条材料的有序映射。
            Map<String, Object> item = new LinkedHashMap<>();
            // 写入材料名称。
            item.put("material_name", material.materialName());
            // 写入材料类型。
            item.put("material_type", material.materialType());
            // 写入材料提交模式。
            item.put("material_mode", material.materialMode());
            // 写入允许的文件扩展名。
            item.put("allowed_extensions", material.allowedExtensions());
            // 写入单个文件最大字节数。
            item.put("max_file_size_bytes", material.maxFileSizeBytes());
            // 写入文本材料最大长度。
            item.put("max_length", material.maxLength());
            // 加入结果列表。
            result.add(item);
        }
        // 返回材料要求列表。
        return result;
    }

    /**
     * 按当前用户视角整理本校名额信息。
     *
     * <p>规则：有该届次管理范围的管理员返回 scope=MANAGER 及全部学校名额记录；普通
     * 用户必须学校归属认证为 VERIFIED 且已关联学校，否则只返回 NO_VERIFIED_SCHOOL，
     * 不暴露任何名额数字；认证用户仅匹配自己学校的那条名额，未配置名额或未设上限
     * 时返回 UNLIMITED，有上限时返回 LIMITED 及上限、已用、剩余（剩余不为负）。</p>
     */
    private Map<String, Object> mySchoolQuota(EditionDetailVO detail, boolean scopedManager) {
        // 取当前登录用户 ID。
        Long userId = currentUserProvider.requireUserId();
        // 查询当前用户记录，用于判断学校归属与认证状态。
        SysUserDO viewer = userMapper.selectById(userId);
        // 创建名额结果的有序映射。
        Map<String, Object> quota = new LinkedHashMap<>();
        // 有该届次管理范围的管理员返回全部名额记录。
        if (scopedManager) {
            // 标记视角为管理员。
            quota.put("scope", "MANAGER");
            // 写入全部学校名额明细。
            quota.put("records", safeQuotas(detail).stream().map(this::quotaMap).toList());
            // 返回管理员视角名额结果。
            return quota;
        }
        // 普通用户视角：必须存在已认证的学校归属，否则不返回名额信息。
        boolean verifiedSchool = viewer != null
                && viewer.getSchoolId() != null
                && "VERIFIED".equalsIgnoreCase(viewer.getSchoolVerificationStatus());
        // 无已认证学校时只返回状态码，不暴露任何名额数字。
        if (!verifiedSchool) {
            quota.put("status", "NO_VERIFIED_SCHOOL");
            // 返回无已认证学校状态。
            return quota;
        }
        // 只按当前用户学校 ID 精确匹配本人学校名额，不返回其他学校记录。
        String schoolId = String.valueOf(viewer.getSchoolId());
        // 从全部名额中过滤出本校那一条，找不到为 null。
        EditionSchoolQuotaVO mine = safeQuotas(detail).stream()
                .filter(item -> schoolId.equals(item.schoolId()))
                .findFirst()
                .orElse(null);
        // 写入当前用户的学校 ID。
        quota.put("school_id", schoolId);
        // 未配置名额或未设上限时视为不限名额。
        if (mine == null || mine.maxTeams() == null) {
            quota.put("status", "UNLIMITED");
            // 返回不限名额状态。
            return quota;
        }
        // 剩余名额下限为 0，避免已用数异常大于上限时出现负数。
        int remaining = Math.max(0, mine.maxTeams() - mine.usedTeams());
        // 标记为有限额状态。
        quota.put("status", "LIMITED");
        // 写入名额上限。
        quota.put("max_teams", mine.maxTeams());
        // 写入已用名额数。
        quota.put("used_teams", mine.usedTeams());
        // 写入剩余名额数。
        quota.put("remaining_teams", remaining);
        // 返回本校名额结果。
        return quota;
    }

    /** 安全读取届次详情中的学校名额列表，null 时归一化为空列表。 */
    private List<EditionSchoolQuotaVO> safeQuotas(EditionDetailVO detail) {
        // 名额列表为空时归一化为空列表，否则原样返回。
        return detail.schoolQuotas() == null ? List.of() : detail.schoolQuotas();
    }

    /** 把单条学校名额转换为对外事实映射，上限为空时剩余数也为空。 */
    private Map<String, Object> quotaMap(EditionSchoolQuotaVO quota) {
        // 创建单条学校名额的有序映射。
        Map<String, Object> item = new LinkedHashMap<>();
        // 写入学校 ID。
        item.put("school_id", quota.schoolId());
        // 写入名额上限。
        item.put("max_teams", quota.maxTeams());
        // 写入已用名额数。
        item.put("used_teams", quota.usedTeams());
        // 上限为空时剩余数也为空，否则按“上限 - 已用”计算且下限为 0。
        item.put("remaining_teams", quota.maxTeams() == null
                ? null
                : Math.max(0, quota.maxTeams() - quota.usedTeams()));
        // 返回单条名额映射。
        return item;
    }
}

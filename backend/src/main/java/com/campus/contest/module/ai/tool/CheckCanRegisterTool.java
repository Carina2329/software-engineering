package com.campus.contest.module.ai.tool;

import com.campus.contest.ai.support.UserTimeText;
import com.campus.contest.common.BizException;
import com.campus.contest.module.ai.service.EditionRuleFacts;
import com.campus.contest.module.ai.service.EligibilityVerdict;
import com.campus.contest.module.ai.service.EligibilityVerdictBuilder;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.model.RegistrationCheckMode;
import com.campus.contest.module.team.support.model.RegistrationEligibilityContext;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import com.campus.contest.module.team.support.service.RegistrationEligibilityService;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资格预检工具。复用 RegistrationEligibilityService.checkCanRegister，
 * 返回的 verdict 由 EligibilityVerdictBuilder 生成，不交给模型。
 *
 * <p>除资格结论外，还带出本届报名条件（人数、跨校、学校认证、截止、名额），
 * 让「我们队能不能报名」「3 个人够不够」这类问题能落到具体条件上。</p>
 *
 * <p>问题明确问的是截止/补报时，先判截止，不拿队伍状态这类无关原因作答。</p>
 */
@Component
@RequiredArgsConstructor
public class CheckCanRegisterTool implements AiTool {

    /** 业务时间按上海时区解释，asOf 时间戳也带该偏移输出。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 届次状态码：1 表示正在报名中。 */
    private static final int EDITION_REGISTERING = 1;
    /** 工具侧队伍人数上限兜底值，超过届次配置时取二者较小值。 */
    private static final int MAX_TEAM_SIZE = 5;
    /** 识别用户是否在问截止/补报口径的关键词表。 */
    private static final List<String> DEADLINE_WORDS = List.of(
            "截止", "补报", "补填", "过期", "错过", "截止后"
    );

    private final CurrentUserProvider currentUserProvider;
    private final AiTeamResolver teamResolver;
    private final RegistrationEligibilityService eligibilityService;
    private final EligibilityVerdictBuilder verdictBuilder;
    private final ContestEditionMapper editionMapper;
    private final SysUserMapper userMapper;
    private final RegistrationSupportMapper supportMapper;
    private final Clock clock;

    /** 工具名固定为 checkCanRegister，供注册表分发与模型 tools 定义引用。 */
    @Override
    public String name() {
        // 返回固定工具名 checkCanRegister。
        return "checkCanRegister";
    }

    /**
     * 执行资格预检并返回确定性结论与报名条件事实。
     *
     * <p>步骤：</p>
     * <ol>
     *   <li>从认证上下文取当前用户，未登录直接由 requireUserId 抛认证异常；</li>
     *   <li>未指定届次时返回 NEED_EDITION 结论，不查询任何数据；</li>
     *   <li>加载届次与规则快照；若用户明确在问截止/补报且该届次已截止，直接返回
     *       DEADLINE_PASSED 结论，避免拿队伍状态等无关原因作答；</li>
     *   <li>解析当前用户在该届次的队伍，解析失败按状态映射为 NO_TEAM / TEAM_AMBIGUOUS /
     *       NOT_VISIBLE / CHECK_FAILED 并返回；</li>
     *   <li>补齐成员人数后调用 {@link RegistrationEligibilityService#checkCanRegister}，
     *       以 SUBMIT 模式复用正式报名资格判定；业务异常转为 CHECK_FAILED 结论而非抛出。</li>
     * </ol>
     *
     * <p>所有分支最终都经 {@link #result} 由 {@link EligibilityVerdictBuilder} 生成
     * verdict 与 facts，模型只负责解释，不能改写结论。</p>
     */
    @Override
    public ToolResult execute(ToolRequest request) {
        // 从认证上下文取当前用户 ID，未登录会直接抛出认证异常。
        Long userId = currentUserProvider.requireUserId();
        // 创建用于承载工具输出事实键值的有序映射。
        Map<String, Object> facts = new LinkedHashMap<>();
        // asOf 使用带 +08:00 偏移的当前时间，说明结论的时效。
        String asOf = OffsetDateTime.now(clock.withZone(BUSINESS_ZONE)).toString();
        // 未指定届次时无法查询资格。
        if (request.editionId() == null) {
            // 缺少届次上下文时无法查询资格，直接返回 NEED_EDITION 提示补充届次。
            return result(facts, new RegistrationEligibilityResult(
                    false, "NEED_EDITION", "请先指定要查询的比赛届次",
                    null, null, null, null, null
            ), null, asOf);
        }
        // 加载届次配置，查询异常时按 null 处理。
        ContestEditionDO edition = loadEdition(request.editionId());
        // 构造届次规则快照，此时还不知道队伍成员人数，memberCount 传 null。
        EditionRuleFacts rule = ruleFacts(edition, userId, null);
        // 用户明确在问截止/补报且该届次已截止时，直接返回截止结论。
        if (asksDeadline(request.message()) && deadlinePassed(edition)) {
            // 用户问的就是「截止后还能不能补报」，直接给截止结论；
            // 此时队伍状态之类的阻塞原因与问题无关，不能拿来当答案。
            facts.put("edition_id", request.editionId());
            // 以 DEADLINE_PASSED 状态返回截止结论，原因带上截止时间文本。
            return result(facts, new RegistrationEligibilityResult(
                    false,
                    EligibilityVerdictBuilder.STATE_DEADLINE_PASSED,
                    "报名已于 " + deadlineText(edition) + " 截止",
                    null, null, null, null, null
            ), rule, asOf);
        }
        // 解析当前用户在该届次下的唯一目标队伍。
        AiTeamResolver.Resolution resolution = teamResolver.resolve(
                userId,
                request.editionId(),
                request.teamId()
        );
        // 解析未命中唯一队伍时，按解析状态映射为稳定结论返回。
        if (resolution.status() != AiTeamResolver.Status.FOUND) {
            // 解析失败时不猜测队伍，把解析状态映射为稳定的 registerState 枚举返回。
            String state = switch (resolution.status()) {
                case NOT_FOUND -> "NO_TEAM";
                case AMBIGUOUS -> "TEAM_AMBIGUOUS";
                case FORBIDDEN -> "NOT_VISIBLE";
                default -> "CHECK_FAILED";
            };
            // 用映射后的状态与提示消息构造失败结论。
            return result(facts, new RegistrationEligibilityResult(
                    false, state, resolution.message(),
                    null, null, null, null, null
            ), rule, asOf);
        }
        // 命中队伍后把队伍 ID 写入事实，便于后续引用。
        facts.put("team_id", resolution.team().getId());
        // 写入队伍名称。
        facts.put("team_name", resolution.team().getTeamName());
        // 写入届次 ID。
        facts.put("edition_id", request.editionId());
        // 解析到队伍后补上有效成员人数，使条件清单可以判断人数是否满足。
        rule = ruleFacts(edition, userId, memberCount(resolution.team().getId()));
        // 调用正式资格校验，异常时降级为 CHECK_FAILED。
        try {
            // 复用正式报名资格校验，SUBMIT 模式表示按提交报名的口径判定。
            RegistrationEligibilityResult eligibility = eligibilityService.checkCanRegister(
                    new RegistrationEligibilityContext(
                            resolution.team().getId(),
                            request.editionId(),
                            null,
                            RegistrationCheckMode.SUBMIT
                    )
            );
            // 校验成功，组装 verdict 与 facts 返回。
            return result(facts, eligibility, rule, asOf);
        } catch (BizException exception) {
            // 资格校验抛出的业务异常降级为 CHECK_FAILED 结论，保留异常消息作为原因，不中断问答。
            return result(facts, new RegistrationEligibilityResult(
                    false,
                    "CHECK_FAILED",
                    exception.getMessage(),
                    null, null, null, null, null
            ), rule, asOf);
        }
    }

    /**
     * 把一次资格校验结果统一组装成工具结果。
     *
     * <p>先生成确定性 verdict，再把 verdict 展开的事实、原始 register_reason、届次规则
     * 数值键（使用 putIfAbsent，避免覆盖 verdict 已写入的键）以及学校名额字段合并进
     * facts，最终返回携带 verdict 的 ToolResult。</p>
     */
    private ToolResult result(
            Map<String, Object> facts,
            RegistrationEligibilityResult eligibility,
            EditionRuleFacts rule,
            String asOf
    ) {
        // 用确定性结论生成器生成 verdict，模型不能改写。
        EligibilityVerdict verdict = verdictBuilder.build(eligibility, rule, asOf);
        // 把 verdict 展开的基础事实合并进 facts。
        facts.putAll(verdictBuilder.facts(verdict));
        // 补充 checkCanRegister 返回的原始原因文本。
        facts.put(EligibilityVerdictBuilder.FACT_REGISTER_REASON, eligibility.reason());
        // 有规则快照时补充人数、跨校与报名开关等数值事实。
        if (rule != null) {
            // 人数/跨校/报名开关直接给到 facts，模型与前端都不必再取一次届次。
            facts.putIfAbsent(EligibilityVerdictBuilder.FACT_MIN_TEAM_SIZE, rule.minTeamSize());
            facts.putIfAbsent(EligibilityVerdictBuilder.FACT_MAX_TEAM_SIZE, rule.maxTeamSize());
            facts.put(EligibilityVerdictBuilder.FACT_CROSS_SCHOOL, rule.crossSchoolAllowed());
            facts.put(EligibilityVerdictBuilder.FACT_REGISTRATION_OPEN, rule.registrationOpen());
        }
        // 写入学校名额 ID。
        facts.put("school_quota_id", eligibility.quotaId());
        // 写入学校名额所属学校 ID。
        facts.put("school_quota_school_id", eligibility.quotaSchoolId());
        // 写入学校名额上限。
        facts.put("school_quota_max", eligibility.maxTeams());
        // 写入学校名额已使用数量。
        facts.put("school_quota_used", eligibility.usedTeams());
        // 返回携带 verdict 的工具结果。
        return new ToolResult(name(), facts, verdict);
    }

    /** 加载届次配置；查询异常时返回 null，后续按“未取到届次”处理（规则快照同样返回 null）。 */
    private ContestEditionDO loadEdition(Long editionId) {
        // 尝试按主键查询届次，查询异常时返回 null 交由后续按“未取到届次”处理。
        try {
            // 查询届次配置记录。
            return editionMapper.selectById(editionId);
        } catch (Exception exception) {
            // 查询失败返回 null，不向上抛出。
            return null;
        }
    }

    /**
     * 从届次配置与当前用户构造规则快照。
     *
     * <p>届次为空返回 null。队伍人数上限取届次配置与工具兜底值 5 的较小值；
     * 跨校开关仅在配置非空时转换，1 视为允许；开放报名要求状态为报名中、已配置
     * 截止时间且当前时间未超过截止时间。学校认证状态按当前用户查询，memberCount
     * 由调用方传入（首次构造时未知则为 null）。</p>
     */
    private EditionRuleFacts ruleFacts(ContestEditionDO edition, Long userId, Integer memberCount) {
        // 届次为空时无法构造规则快照，返回 null。
        if (edition == null) {
            return null;
        }
        // 人数上限不超过工具兜底值 5，避免届次配置异常时展示过宽区间。
        Integer max = edition.getMaxTeamSize() == null
                ? MAX_TEAM_SIZE
                : Math.min(MAX_TEAM_SIZE, edition.getMaxTeamSize());
        // 配置了跨校开关时把 1 转为 true，其余转为 false；未配置则保持 null。
        Boolean crossSchoolAllowed = edition.getCrossSchoolTeamAllowed() == null
                ? null
                : Integer.valueOf(1).equals(edition.getCrossSchoolTeamAllowed());
        // 开放报名需同时满足：状态为报名中、有截止时间、当前未超过截止时间。
        boolean open = Integer.valueOf(EDITION_REGISTERING).equals(edition.getStatus())
                && edition.getRegisterDeadline() != null
                && !LocalDateTime.now(clock).isAfter(edition.getRegisterDeadline());
        // 组装规则快照，截止时间转为可读文本，学校认证状态按当前用户查询。
        return new EditionRuleFacts(
                edition.getMinTeamSize(),
                max,
                crossSchoolAllowed,
                UserTimeText.readable(edition.getRegisterDeadline()),
                memberCount,
                schoolVerificationStatus(userId),
                open
        );
    }

    /** 查询当前用户的学校认证状态；用户不存在或查询异常返回 null，表示未取到而非未认证。 */
    private String schoolVerificationStatus(Long userId) {
        // 查询异常时返回 null，表示未取到而非未认证。
        try {
            // 按用户 ID 查询用户记录。
            SysUserDO user = userMapper.selectById(userId);
            // 用户不存在返回 null，否则返回其学校认证状态。
            return user == null ? null : user.getSchoolVerificationStatus();
        } catch (Exception exception) {
            // 查询失败返回 null。
            return null;
        }
    }

    /** 统计队伍的有效成员数量；查询异常返回 null，表示未取到而非 0 人。 */
    private Integer memberCount(Long teamId) {
        // 查询异常时返回 null，表示未取到而非 0 人。
        try {
            // 查询队伍当前有效成员列表并返回其数量。
            return supportMapper.selectActiveMembers(teamId).size();
        } catch (Exception exception) {
            // 查询失败返回 null。
            return null;
        }
    }

    /**
     * 判断届次是否已过报名期：届次为空视为未过；状态不是报名中一律视为已截止；
     * 报名中且配置了截止时间时，当前时间晚于截止时间即为已过。
     */
    private boolean deadlinePassed(ContestEditionDO edition) {
        // 届次为空时无法判断，按未过处理。
        if (edition == null) {
            return false;
        }
        // 状态不是报名中时一律视为已截止。
        if (!Integer.valueOf(EDITION_REGISTERING).equals(edition.getStatus())) {
            return true;
        }
        // 报名中时，配置了截止时间且当前时间晚于截止时间即为已过。
        return edition.getRegisterDeadline() != null
                && LocalDateTime.now(clock).isAfter(edition.getRegisterDeadline());
    }

    /** 返回报名截止时间的可读文本（北京时间），届次或截止时间缺失时返回兜底表述。 */
    private String deadlineText(ContestEditionDO edition) {
        // 届次或截止时间缺失时返回兜底表述。
        if (edition == null || edition.getRegisterDeadline() == null) {
            return "该届次的报名截止时间";
        }
        // 否则把截止时间转为北京时间可读文本。
        return UserTimeText.readable(edition.getRegisterDeadline());
    }

    /** 判断用户问题中是否出现截止、补报等关键词；空问题返回 false。 */
    private boolean asksDeadline(String question) {
        // 空问题或纯空白问题不认为在问截止。
        if (question == null || question.isBlank()) {
            return false;
        }
        // 逐个检查截止/补报类关键词。
        for (String word : DEADLINE_WORDS) {
            // 命中任一关键词即认为在问截止口径。
            if (question.contains(word)) {
                return true;
            }
        }
        // 未命中返回 false。
        return false;
    }
}

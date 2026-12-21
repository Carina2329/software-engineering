package com.campus.contest.module.ai.service;

import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资格结论唯一生成器。
 *
 * <p>3.7.1 与 4.3 只描述契约，代码里只保留这一个实现：根据 checkCanRegister
 * 结果与届次规则生成固定模板 headline、条件清单和 fact 键，模型不得参与。</p>
 */
@Component
public class EligibilityVerdictBuilder {

    /** 事实键：当前是否可以报名（布尔）。 */
    public static final String FACT_CAN_REGISTER = "can_register";
    /** 事实键：报名状态枚举码。 */
    public static final String FACT_REGISTER_STATE = "register_state";
    /** 事实键：checkCanRegister 返回的原始原因文本。 */
    public static final String FACT_REGISTER_REASON = "register_reason";
    /** 事实键：阻塞原因列表。 */
    public static final String FACT_BLOCKING_REASONS = "blocking_reasons";
    /** 事实键：去掉前缀后的中文阻塞原因文本。 */
    public static final String FACT_BLOCKING_REASON_TEXT = "blocking_reason_text";
    /** 事实键：渲染后的报名条件清单文本列表。 */
    public static final String FACT_CONDITIONS = "requirement_conditions";
    /** 事实键：最少队伍人数。 */
    public static final String FACT_MIN_TEAM_SIZE = "min_team_size";
    /** 事实键：最多队伍人数。 */
    public static final String FACT_MAX_TEAM_SIZE = "max_team_size";
    /** 事实键：是否允许跨校组队。 */
    public static final String FACT_CROSS_SCHOOL = "cross_school_team_allowed";
    /** 事实键：报名截止时间文本。 */
    public static final String FACT_REGISTER_DEADLINE = "register_deadline";
    /** 事实键：当前队伍有效成员人数。 */
    public static final String FACT_MEMBER_COUNT = "team_member_count";
    /** 事实键：当前用户学校认证状态。 */
    public static final String FACT_SCHOOL_VERIFICATION = "school_verification_status";
    /** 事实键：当前是否处于开放报名状态。 */
    public static final String FACT_REGISTRATION_OPEN = "registration_open";
    /** 事实键：截止已过时的补充说明文本。 */
    public static final String FACT_DEADLINE_NOTE = "deadline_note";

    /** 报名状态枚举：报名时间已过，用于截止口径判定与补充说明生成。 */
    public static final String STATE_DEADLINE_PASSED = "DEADLINE_PASSED";

    /** 不带届次规则快照的便捷重载，条件清单为空，仅生成结论与基础 facts。 */
    public EligibilityVerdict build(RegistrationEligibilityResult result, String asOf) {
        // 没有届次规则快照时传 null，条件清单为空，仅生成结论与基础 facts。
        return build(result, null, asOf);
    }

    /**
     * 根据资格校验结果与届次规则快照生成确定性资格结论。
     *
     * <p>约束：本方法输出固定模板，模型不得参与改写。步骤：先按规则生成条件清单；
     * result 为空时返回“暂时无法确认”的 UNKNOWN 结论；可报名时 headline 固定为
     * “当前可以报名”且阻塞原因为空列表；不可报名时把 state 作为唯一阻塞原因，
     * 并通过 {@link #humanReason} 把枚举码翻译成中文拼进 headline。</p>
     *
     * @param result checkCanRegister 的返回结果，可为 null 表示未取到
     * @param rule   届次规则快照，可为 null 表示未取到届次配置
     * @param asOf   结论生成时间文本
     */
    public EligibilityVerdict build(
            RegistrationEligibilityResult result,
            EditionRuleFacts rule,
            String asOf
    ) {
        // 先根据资格结果与届次规则生成逐条报名条件快照。
        List<EligibilityCondition> conditions = conditions(result, rule);
        // 未取到校验结果时返回 UNKNOWN 结论，不猜测能否报名。
        if (result == null) {
            // 未取到校验结果时明确标记 UNKNOWN，不猜测可报名或不可报名。
            return new EligibilityVerdict(
                    false,
                    "UNKNOWN",
                    "暂时无法确认报名资格",
                    List.of("UNKNOWN"),
                    conditions,
                    asOf
            );
        }
        // 状态码缺失时归一化为 UNKNOWN。
        String state = result.registerState() == null ? "UNKNOWN" : result.registerState();
        // 取后端返回的原始原因文本，供中文翻译兜底。
        String reason = result.reason();
        // 可以报名时输出固定 headline 和空阻塞原因列表。
        if (result.canRegister()) {
            // 返回可报名的确定性结论。
            return new EligibilityVerdict(
                    true,
                    state,
                    "当前可以报名",
                    List.of(),
                    conditions,
                    asOf
            );
        }
        // 不可报名时以 registerState 作为阻塞原因码，headline 使用翻译后的中文原因。
        List<String> blockingReasons = List.of(state);
        // 把状态码与原因统一翻译成中文说明。
        String reasonText = humanReason(state, reason);
        // 返回不可报名的确定性结论，headline 拼上中文原因。
        return new EligibilityVerdict(
                false,
                state,
                "当前不能报名：" + reasonText,
                blockingReasons,
                conditions,
                asOf
        );
    }

    /**
     * 把 register_state / reason 统一翻成中文口径：绝不能把 MEMBERS_INVALID 这类
     * 枚举码直接交给模型或写进回答（模型会照抄给用户）。
     */
    public static String humanReason(String state, String reason) {
        // 后端已给出中文原因时优先照用（信息更全）；只有缺失或仍是枚举码时才按状态兜底翻译。
        if (reason != null && !reason.isBlank() && !looksLikeCode(reason)) {
            return reason;
        }
        // 按状态码映射成固定的中文原因，未知状态为 null。
        String human = switch (state == null ? "" : state) {
            case "DEADLINE_PASSED" -> "报名时间已过，截止后不设补报";
            case "MEMBERS_INVALID" -> "队伍成员不符合要求（人数或学校归属不合规）";
            case "SCHOOL_QUOTA_FULL" -> "本校名额已用满";
            case "NOT_INVITED" -> "本届只接受邀请队伍报名";
            case "NOT_QUALIFIED" -> "本届只接受晋级队伍报名";
            case "ALREADY_REGISTERED" -> "队伍已有进行中的报名，无需重复提交";
            case "NEED_EDITION" -> "请先指定要查询的比赛届次";
            default -> null;
        };
        // 映射到则用中文原因，否则返回通用兜底提示。
        return human != null ? human : "存在未满足的报名条件";
    }

    /** 形如 MEMBERS_INVALID 的全大写下划线串，一律视为内部枚举码，不出现在回答里。 */
    private static boolean looksLikeCode(String text) {
        // 全大写下划线且长度至少 3 的文本视为内部枚举码。
        return text.matches("[A-Z][A-Z0-9_]{2,}");
    }

    /** headline 去掉固定前缀后的中文原因，供 prompt 与组装器直接引用。 */
    private static String headlineReason(EligibilityVerdict verdict) {
        // headline 为空时归一化为空串。
        String headline = verdict.headline() == null ? "" : verdict.headline();
        // 定义不可报名 headline 的固定前缀。
        String prefix = "当前不能报名：";
        // 去掉固定前缀，只保留中文阻碍原因。
        return headline.startsWith(prefix) ? headline.substring(prefix.length()) : headline;
    }

    /**
     * 把确定性结论展开成供模型与覆盖校验使用的事实键值表。
     *
     * <p>基础键包括 can_register、register_state、blocking_reasons 与去前缀的中文
     * blocking_reason_text；随后逐条渲染条件清单并补充对应数值型事实键；若状态为
     * DEADLINE_PASSED，额外写入 deadline_note 说明截止后不受理补报。使用
     * LinkedHashMap 保持键顺序稳定，便于调试与测试比对。</p>
     */
    public Map<String, Object> facts(EligibilityVerdict verdict) {
        // 用 LinkedHashMap 保持事实键的输出顺序稳定。
        Map<String, Object> facts = new LinkedHashMap<>();
        // 写入是否可以报名的基础事实。
        facts.put(FACT_CAN_REGISTER, verdict.canRegister());
        // 写入报名状态枚举码。
        facts.put(FACT_REGISTER_STATE, verdict.registerState());
        // 写入阻塞原因列表。
        facts.put(FACT_BLOCKING_REASONS, verdict.blockingReasons());
        // 写入去掉前缀后的中文阻塞原因文本。
        facts.put(FACT_BLOCKING_REASON_TEXT, headlineReason(verdict));
        // 收集渲染后的报名条件清单行。
        List<String> conditionLines = new ArrayList<>();
        // 逐条渲染条件并同步补充对应的数值型事实键。
        for (EligibilityCondition condition : verdict.conditions()) {
            // 以“标签：要求”作为条件行主体。
            StringBuilder line = new StringBuilder(condition.label())
                    .append("：").append(condition.requirement());
            // 有当前值且非空时用括号追加。
            if (condition.current() != null && !condition.current().isBlank()) {
                line.append("（").append(condition.current()).append("）");
            }
            // 明确不满足时追加“未满足”标记。
            if (Boolean.FALSE.equals(condition.satisfied())) {
                line.append(" —— 未满足");
            }
            // 把渲染好的条件行加入清单。
            conditionLines.add(line.toString());
            // 把该条件对应的数值/文本事实写入 facts。
            appendConditionFact(facts, condition);
        }
        // 写入完整条件清单文本列表。
        facts.put(FACT_CONDITIONS, conditionLines);
        // 截止已过时补充一条明确口径，避免模型自行编造“可以补报”。
        if (STATE_DEADLINE_PASSED.equals(verdict.registerState())) {
            // 拼装包含截止时间的截止说明文本。
            facts.put(FACT_DEADLINE_NOTE, "报名已于 " + deadlineText(verdict)
                    + " 截止，截止后平台不再受理补报，也没有自助补报入口。");
        }
        return facts;
    }

    /** 条件清单也只以事实形式暴露，回答正文由资格回答组装器生成。 */
    private void appendConditionFact(Map<String, Object> facts, EligibilityCondition condition) {
        // 按条件键分支，把条件值映射为对应的事实键。
        switch (condition.key()) {
            case EligibilityCondition.KEY_TEAM_SIZE -> {
                // requirement 已含人数区间，这里只补当前人数，避免覆盖 getEditionBrief 的数值键。
                if (condition.current() != null) {
                    facts.put(FACT_MEMBER_COUNT, condition.current());
                }
            }
            case EligibilityCondition.KEY_SCHOOL_VERIFIED -> {
                // 有学校认证状态时写入对应事实键。
                if (condition.current() != null) {
                    facts.put(FACT_SCHOOL_VERIFICATION, condition.current());
                }
            }
            case EligibilityCondition.KEY_DEADLINE -> {
                // 有截止时间要求文本时写入对应事实键。
                if (condition.requirement() != null) {
                    facts.put(FACT_REGISTER_DEADLINE, condition.requirement());
                }
            }
            default -> {
                // 跨校与名额走各自工具已有的键，这里不重复写。
            }
        }
    }

    /** 取出截止条件的要求文本用于拼装补充说明，未生成截止条件时返回兜底词“截止时间”。 */
    private String deadlineText(EligibilityVerdict verdict) {
        // 遍历条件快照查找截止条件。
        for (EligibilityCondition condition : verdict.conditions()) {
            // 找到 KEY_DEADLINE 条件即返回其要求文本。
            if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
                return condition.requirement();
            }
        }
        // 未生成截止条件时返回兜底词。
        return "截止时间";
    }

    /**
     * 按届次规则与资格结果生成逐条报名条件快照。
     *
     * <p>无规则快照时返回空列表。各条件仅在对应配置非空时生成：人数条件在取到
     * 当前人数时判断是否落在区间内，否则 satisfied 为 null；跨校条件只陈述规则、
     * 不判定满足与否；学校认证条件以 VERIFIED（忽略大小写）判定满足；截止条件以
     * registrationOpen 作为 satisfied；名额条件仅在结果带 maxTeams 时生成，并用
     * usedTeams &lt; maxTeams 判定是否仍有剩余。返回值不可变。</p>
     */
    private List<EligibilityCondition> conditions(
            RegistrationEligibilityResult result,
            EditionRuleFacts rule
    ) {
        // 没有届次规则快照时无法生成任何条件，返回空列表。
        if (rule == null) {
            return List.of();
        }
        // 准备收集逐条报名条件。
        List<EligibilityCondition> conditions = new ArrayList<>();
        // 人数条件：任一上下限非空即生成；缺少当前人数时不判断是否满足。
        if (rule.minTeamSize() != null || rule.maxTeamSize() != null) {
            // 拼装“队伍人数 min–max 人”的要求文本，缺失边界显示“不限”。
            String requirement = "队伍人数 " + (rule.minTeamSize() == null ? "不限" : rule.minTeamSize())
                    + "–" + (rule.maxTeamSize() == null ? "不限" : rule.maxTeamSize()) + " 人";
            // 有当前人数时生成“你队当前 N 人”的说明，否则为 null。
            String current = rule.memberCount() == null ? null : "你队当前 " + rule.memberCount() + " 人";
            // 默认不判断人数是否满足。
            Boolean satisfied = null;
            // 取到当前人数时才计算是否落在区间内。
            if (rule.memberCount() != null) {
                // 下限缺失按 1 处理。
                int min = rule.minTeamSize() == null ? 1 : rule.minTeamSize();
                // 上限缺失按 Integer.MAX_VALUE 处理。
                int max = rule.maxTeamSize() == null ? Integer.MAX_VALUE : rule.maxTeamSize();
                // 当前人数在闭区间内即视为满足。
                satisfied = rule.memberCount() >= min && rule.memberCount() <= max;
            }
            // 把人数条件加入条件清单。
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_TEAM_SIZE,
                    "队伍人数要求",
                    requirement,
                    current,
                    satisfied
            ));
        }
        // 跨校条件：只陈述届次规则，satisfied 恒为 null（不涉及个人是否满足）。
        if (rule.crossSchoolAllowed() != null) {
            // 按跨校开关生成“允许/不允许跨校组队”的说明。
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_CROSS_SCHOOL,
                    "跨校组队",
                    Boolean.TRUE.equals(rule.crossSchoolAllowed()) ? "允许跨校组队" : "本届不允许跨校组队",
                    null,
                    null
            ));
        }
        // 学校认证条件：取到认证状态时生成，仅 VERIFIED 视为满足。
        if (rule.schoolVerificationStatus() != null) {
            // 写入认证要求、当前状态与是否 VERIFIED 的判定结果。
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_SCHOOL_VERIFIED,
                    "学校认证",
                    "队长与成员的学校归属需审核通过后才能报名",
                    "你的账号学校认证状态：" + rule.schoolVerificationStatus(),
                    "VERIFIED".equalsIgnoreCase(rule.schoolVerificationStatus())
            ));
        }
        // 截止条件：requirement 为截止时间文本，satisfied 直接复用届次是否开放报名。
        if (rule.registerDeadline() != null) {
            // 报名关闭时补充“报名已关闭”当前状态，并复用开放报名开关作为 satisfied。
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_DEADLINE,
                    "报名截止",
                    rule.registerDeadline(),
                    Boolean.FALSE.equals(rule.registrationOpen()) ? "报名已关闭" : null,
                    rule.registrationOpen()
            ));
        }
        // 名额条件：仅在资格结果带出本校名额上限时生成；缺少已用数时无法判断是否满足。
        if (result != null && result.maxTeams() != null) {
            // 有已用数时生成“本校已用 N 队”，否则为 null。
            String current = result.usedTeams() == null
                    ? null
                    : "本校已用 " + result.usedTeams() + " 队";
            // 有已用数时按“已用 < 上限”判断是否仍满足，否则不判断。
            Boolean satisfied = result.usedTeams() == null
                    ? null
                    : result.usedTeams() < result.maxTeams();
            // 把学校名额条件加入条件清单。
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_SCHOOL_QUOTA,
                    "本校报名名额",
                    "上限 " + result.maxTeams() + " 队",
                    current,
                    satisfied
            ));
        }
        // 返回不可变的条件清单副本。
        return List.copyOf(conditions);
    }
}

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

    public static final String FACT_CAN_REGISTER = "can_register";
    public static final String FACT_REGISTER_STATE = "register_state";
    public static final String FACT_REGISTER_REASON = "register_reason";
    public static final String FACT_BLOCKING_REASONS = "blocking_reasons";
    public static final String FACT_BLOCKING_REASON_TEXT = "blocking_reason_text";
    public static final String FACT_CONDITIONS = "requirement_conditions";
    public static final String FACT_MIN_TEAM_SIZE = "min_team_size";
    public static final String FACT_MAX_TEAM_SIZE = "max_team_size";
    public static final String FACT_CROSS_SCHOOL = "cross_school_team_allowed";
    public static final String FACT_REGISTER_DEADLINE = "register_deadline";
    public static final String FACT_MEMBER_COUNT = "team_member_count";
    public static final String FACT_SCHOOL_VERIFICATION = "school_verification_status";
    public static final String FACT_REGISTRATION_OPEN = "registration_open";
    public static final String FACT_DEADLINE_NOTE = "deadline_note";

    public static final String STATE_DEADLINE_PASSED = "DEADLINE_PASSED";

    public EligibilityVerdict build(RegistrationEligibilityResult result, String asOf) {
        return build(result, null, asOf);
    }

    public EligibilityVerdict build(
            RegistrationEligibilityResult result,
            EditionRuleFacts rule,
            String asOf
    ) {
        List<EligibilityCondition> conditions = conditions(result, rule);
        if (result == null) {
            return new EligibilityVerdict(
                    false,
                    "UNKNOWN",
                    "暂时无法确认报名资格",
                    List.of("UNKNOWN"),
                    conditions,
                    asOf
            );
        }
        String state = result.registerState() == null ? "UNKNOWN" : result.registerState();
        String reason = result.reason();
        if (result.canRegister()) {
            return new EligibilityVerdict(
                    true,
                    state,
                    "当前可以报名",
                    List.of(),
                    conditions,
                    asOf
            );
        }
        List<String> blockingReasons = List.of(state);
        String reasonText = humanReason(state, reason);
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
        return human != null ? human : "存在未满足的报名条件";
    }

    /** 形如 MEMBERS_INVALID 的全大写下划线串，一律视为内部枚举码，不出现在回答里。 */
    private static boolean looksLikeCode(String text) {
        return text.matches("[A-Z][A-Z0-9_]{2,}");
    }

    /** headline 去掉固定前缀后的中文原因，供 prompt 与组装器直接引用。 */
    private static String headlineReason(EligibilityVerdict verdict) {
        String headline = verdict.headline() == null ? "" : verdict.headline();
        String prefix = "当前不能报名：";
        return headline.startsWith(prefix) ? headline.substring(prefix.length()) : headline;
    }

    public Map<String, Object> facts(EligibilityVerdict verdict) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put(FACT_CAN_REGISTER, verdict.canRegister());
        facts.put(FACT_REGISTER_STATE, verdict.registerState());
        facts.put(FACT_BLOCKING_REASONS, verdict.blockingReasons());
        facts.put(FACT_BLOCKING_REASON_TEXT, headlineReason(verdict));
        List<String> conditionLines = new ArrayList<>();
        for (EligibilityCondition condition : verdict.conditions()) {
            StringBuilder line = new StringBuilder(condition.label())
                    .append("：").append(condition.requirement());
            if (condition.current() != null && !condition.current().isBlank()) {
                line.append("（").append(condition.current()).append("）");
            }
            if (Boolean.FALSE.equals(condition.satisfied())) {
                line.append(" —— 未满足");
            }
            conditionLines.add(line.toString());
            appendConditionFact(facts, condition);
        }
        facts.put(FACT_CONDITIONS, conditionLines);
        if (STATE_DEADLINE_PASSED.equals(verdict.registerState())) {
            facts.put(FACT_DEADLINE_NOTE, "报名已于 " + deadlineText(verdict)
                    + " 截止，截止后平台不再受理补报，也没有自助补报入口。");
        }
        return facts;
    }

    /** 条件清单也只以事实形式暴露，回答正文由资格回答组装器生成。 */
    private void appendConditionFact(Map<String, Object> facts, EligibilityCondition condition) {
        switch (condition.key()) {
            case EligibilityCondition.KEY_TEAM_SIZE -> {
                // requirement 已含人数区间，这里只补当前人数，避免覆盖 getEditionBrief 的数值键。
                if (condition.current() != null) {
                    facts.put(FACT_MEMBER_COUNT, condition.current());
                }
            }
            case EligibilityCondition.KEY_SCHOOL_VERIFIED -> {
                if (condition.current() != null) {
                    facts.put(FACT_SCHOOL_VERIFICATION, condition.current());
                }
            }
            case EligibilityCondition.KEY_DEADLINE -> {
                if (condition.requirement() != null) {
                    facts.put(FACT_REGISTER_DEADLINE, condition.requirement());
                }
            }
            default -> {
                // 跨校与名额走各自工具已有的键，这里不重复写。
            }
        }
    }

    private String deadlineText(EligibilityVerdict verdict) {
        for (EligibilityCondition condition : verdict.conditions()) {
            if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
                return condition.requirement();
            }
        }
        return "截止时间";
    }

    private List<EligibilityCondition> conditions(
            RegistrationEligibilityResult result,
            EditionRuleFacts rule
    ) {
        if (rule == null) {
            return List.of();
        }
        List<EligibilityCondition> conditions = new ArrayList<>();
        if (rule.minTeamSize() != null || rule.maxTeamSize() != null) {
            String requirement = "队伍人数 " + (rule.minTeamSize() == null ? "不限" : rule.minTeamSize())
                    + "–" + (rule.maxTeamSize() == null ? "不限" : rule.maxTeamSize()) + " 人";
            String current = rule.memberCount() == null ? null : "你队当前 " + rule.memberCount() + " 人";
            Boolean satisfied = null;
            if (rule.memberCount() != null) {
                int min = rule.minTeamSize() == null ? 1 : rule.minTeamSize();
                int max = rule.maxTeamSize() == null ? Integer.MAX_VALUE : rule.maxTeamSize();
                satisfied = rule.memberCount() >= min && rule.memberCount() <= max;
            }
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_TEAM_SIZE,
                    "队伍人数要求",
                    requirement,
                    current,
                    satisfied
            ));
        }
        if (rule.crossSchoolAllowed() != null) {
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_CROSS_SCHOOL,
                    "跨校组队",
                    Boolean.TRUE.equals(rule.crossSchoolAllowed()) ? "允许跨校组队" : "本届不允许跨校组队",
                    null,
                    null
            ));
        }
        if (rule.schoolVerificationStatus() != null) {
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_SCHOOL_VERIFIED,
                    "学校认证",
                    "队长与成员的学校归属需审核通过后才能报名",
                    "你的账号学校认证状态：" + rule.schoolVerificationStatus(),
                    "VERIFIED".equalsIgnoreCase(rule.schoolVerificationStatus())
            ));
        }
        if (rule.registerDeadline() != null) {
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_DEADLINE,
                    "报名截止",
                    rule.registerDeadline(),
                    Boolean.FALSE.equals(rule.registrationOpen()) ? "报名已关闭" : null,
                    rule.registrationOpen()
            ));
        }
        if (result != null && result.maxTeams() != null) {
            String current = result.usedTeams() == null
                    ? null
                    : "本校已用 " + result.usedTeams() + " 队";
            Boolean satisfied = result.usedTeams() == null
                    ? null
                    : result.usedTeams() < result.maxTeams();
            conditions.add(new EligibilityCondition(
                    EligibilityCondition.KEY_SCHOOL_QUOTA,
                    "本校报名名额",
                    "上限 " + result.maxTeams() + " 队",
                    current,
                    satisfied
            ));
        }
        return List.copyOf(conditions);
    }
}

package com.campus.contest.module.ai.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 资格回答组装器。
 *
 * <p>模型只负责解释，真正的报名条件由后端给出：这里把 verdict.conditions 拼成
 * 「本届报名条件」清单，并针对用户实际问到的条件做裁剪，避免答非所问，
 * 也避免把无关字段整段罗列。</p>
 *
 * <p>两类用途：</p>
 * <ol>
 *   <li>模型回答可用时，作为补充块追加（已提到的条件不重复）；</li>
 *   <li>模型降级/整段被守卫剔除时，直接生成完整回答，替代原来只有
 *       headline + 「暂时无法确认」的兜底。</li>
 * </ol>
 */
@Component
public class EligibilityAnswerComposer {

    /** 用户问题里出现这些词，认定他在问对应条件。 */
    private static final List<Keyword> KEYWORDS = List.of(
            new Keyword(EligibilityCondition.KEY_TEAM_SIZE,
                    List.of("人数", "几个", "多少人", "队伍规模", "人够", "队员")),
            new Keyword(EligibilityCondition.KEY_SCHOOL_VERIFIED,
                    List.of("认证", "学校归属", "审核通过", "学校没", "学校未")),
            new Keyword(EligibilityCondition.KEY_DEADLINE,
                    List.of("截止", "补报", "补填", "过期", "错过", "报名时间", "什么时候")),
            new Keyword(EligibilityCondition.KEY_CROSS_SCHOOL,
                    List.of("跨校", "外校", "其他学校", "别的学校", "不同学校")),
            new Keyword(EligibilityCondition.KEY_SCHOOL_QUOTA,
                    List.of("名额"))
    );

    /**
     * 完整回答：平台结论 + 相关条件 + 下一步。用于降级与守卫剔除后。
     */
    public String compose(EligibilityVerdict verdict, String question) {
        if (verdict == null) {
            return "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
        }
        if (asksDeadline(question) && deadlineCondition(verdict) != null) {
            // 问的是「截止/补报」时，先给截止口径，不拿队伍状态这类无关原因开篇。
            return deadlineAnswer(verdict);
        }
        StringBuilder builder = new StringBuilder();
        String asked = askedAnswer(verdict, question);
        builder.append("【平台核验结论】").append(asked).append('。');
        String block = conditionsBlock(verdict, question, asked);
        if (!block.isBlank()) {
            builder.append(' ').append(block);
        }
        // 条件清单里没写到真正的阻碍时，单独补一句，避免「答了所问、却没说为什么不能报」。
        String headline = verdict.headline() == null ? "" : verdict.headline();
        String headlineCore = headline.startsWith("当前不能报名：")
                ? headline.substring("当前不能报名：".length()) : headline;
        boolean blockerCovered = !headlineCore.isBlank()
                && (block.contains(headlineCore) || asked.contains(headlineCore));
        if (!verdict.canRegister() && !headlineCore.isBlank() && !blockerCovered) {
            builder.append(" 另：").append(headline).append('。');
        }
        builder.append(" 下一步：").append(nextStep(verdict));
        return builder.toString();
    }

    /**
     * 先回答用户实际问到的那条条件（人数 / 学校认证 / 跨校 / 名额），
     * 没有指向具体条件时才回整条结论，避免「问人数却只答跨校」。
     */
    private String askedAnswer(EligibilityVerdict verdict, String question) {
        String text = question == null ? "" : question;
        EligibilityCondition size = condition(verdict, EligibilityCondition.KEY_TEAM_SIZE);
        if (size != null && (containsAny(text, KEYWORDS.get(0).words()) || asksHeadcount(text))) {
            return "你问的人数条件：" + size.requirement()
                    + (size.current() == null ? "" : "（" + size.current() + "）")
                    + "，人数这一项" + (Boolean.FALSE.equals(size.satisfied()) ? "不符合要求" : "符合要求");
        }
        EligibilityCondition verified = condition(verdict, EligibilityCondition.KEY_SCHOOL_VERIFIED);
        if (verified != null && containsAny(text, KEYWORDS.get(1).words())) {
            String current = verified.current() == null ? "" : verified.current();
            String currentText = current.isBlank()
                    ? ""
                    : "（" + (current.startsWith("你的账号") ? current : "你的账号学校认证状态：" + current) + "）";
            return "你问的学校认证条件：" + verified.requirement() + currentText
                    + "，这一项" + (Boolean.FALSE.equals(verified.satisfied()) ? "尚未满足" : "已满足");
        }
        EligibilityCondition cross = condition(verdict, EligibilityCondition.KEY_CROSS_SCHOOL);
        if (cross != null && containsAny(text, KEYWORDS.get(3).words())) {
            return "你问的跨校组队条件：" + cross.requirement();
        }
        EligibilityCondition quota = condition(verdict, EligibilityCondition.KEY_SCHOOL_QUOTA);
        if (quota != null && containsAny(text, KEYWORDS.get(4).words())) {
            return "你问的名额条件：" + quota.requirement()
                    + (quota.current() == null ? "" : "（" + quota.current() + "）");
        }
        return verdict.headline();
    }

    private EligibilityCondition condition(EligibilityVerdict verdict, String key) {
        if (verdict.conditions() == null) {
            return null;
        }
        for (EligibilityCondition item : verdict.conditions()) {
            if (key.equals(item.key())) {
                return item;
            }
        }
        return null;
    }

    /** 「3个人够不够」「两个人能报吗」这类没有出现「人数」二字，但明确在问人数。 */
    private boolean asksHeadcount(String text) {
        return text != null && text.matches(".*[0-9一二三四五六七八九十两]\\s*(个|名)?人.*");
    }

    private boolean containsAny(String text, List<String> words) {        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private String deadlineAnswer(EligibilityVerdict verdict) {
        EligibilityCondition deadline = deadlineCondition(verdict);
        boolean closed = Boolean.FALSE.equals(deadline.satisfied())
                || EligibilityVerdictBuilder.STATE_DEADLINE_PASSED.equals(verdict.registerState());
        StringBuilder builder = new StringBuilder();
        builder.append("【平台核验结论】报名截止时间：")
                .append(deadline.requirement()).append("（北京时间）。\n");
        if (closed) {
            builder.append("报名已截止，截止后平台不再受理补报，也没有自助补报入口；");
        } else {
            builder.append("目前仍在报名期内，请在截止前提交；截止后平台不再受理补报，也没有自助补报入口；");
        }
        builder.append("如属系统故障导致的漏报，请联系该届次管理员核实处理。");
        // 截止口径答完后，若队伍当前还有别的阻碍，补一句说明，避免只答了时间没说为什么不能报。
        String headline = verdict.headline() == null ? "" : verdict.headline();
        if (!verdict.canRegister() && !headline.isBlank()) {
            builder.append("另：你们队当前仍有一个报名阻碍——").append(headline).append('。');
        }
        return builder.toString();
    }

    private boolean asksDeadline(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        for (String word : List.of("截止", "补报", "补填", "过期", "错过")) {
            if (question.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private EligibilityCondition deadlineCondition(EligibilityVerdict verdict) {
        if (verdict.conditions() == null) {
            return null;
        }
        for (EligibilityCondition condition : verdict.conditions()) {
            if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
                return condition;
            }
        }
        return null;
    }

    /**
     * 条件清单块。只列出与问题相关（或与阻塞原因相关）的条件；
     * 已经出现在模型回答里的条件不重复列出。
     */
    public String conditionsBlock(EligibilityVerdict verdict, String question, String existingAnswer) {
        if (verdict == null || verdict.conditions() == null || verdict.conditions().isEmpty()) {
            return "";
        }
        Set<String> targets = targetKeys(verdict, question);
        String answer = existingAnswer == null ? "" : existingAnswer;
        List<String> lines = new ArrayList<>();
        for (EligibilityCondition condition : verdict.conditions()) {
            if (!targets.contains(condition.key())) {
                continue;
            }
            if (alreadyMentioned(condition, answer)) {
                continue;
            }
            lines.add("- " + render(condition));
        }
        if (lines.isEmpty()) {
            return "";
        }
        // 单行输出：流式按行切分 delta 会吃掉换行，用「；」和序号保证粘起来也读得通。
        return "本届报名条件：" + String.join("；", lines) + "。";
    }

    private Set<String> targetKeys(EligibilityVerdict verdict, String question) {
        String text = question == null ? "" : question;
        Set<String> keys = new LinkedHashSet<>();
        for (Keyword keyword : KEYWORDS) {
            for (String word : keyword.words()) {
                if (text.contains(word)) {
                    keys.add(keyword.key());
                    break;
                }
            }
        }
        if (keys.isEmpty()) {
            // 用户只问「能不能报名」，没有指向具体条件：把本届条件全列出来。
            verdict.conditions().forEach(condition -> keys.add(condition.key()));
            return keys;
        }
        String stateKey = stateKey(verdict.registerState());
        if (stateKey != null) {
            keys.add(stateKey);
        }
        return keys;
    }

    private String stateKey(String registerState) {
        if (registerState == null) {
            return null;
        }
        return switch (registerState) {
            case "DEADLINE_PASSED" -> EligibilityCondition.KEY_DEADLINE;
            case "SCHOOL_QUOTA_FULL" -> EligibilityCondition.KEY_SCHOOL_QUOTA;
            case "MEMBERS_INVALID" -> EligibilityCondition.KEY_TEAM_SIZE;
            default -> null;
        };
    }

    /**
     * 只有回答里已经写出这条条件的完整要求（含具体数值/日期）才算「提过」，
     * 否则「报名已截止」这种概述会让「截止到 2027年1月15日 23:59」整条被漏掉。
     */
    private boolean alreadyMentioned(EligibilityCondition condition, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String requirement = condition.requirement();
        if (requirement == null || requirement.isBlank()) {
            return false;
        }
        return answer.contains(requirement);
    }

    private String render(EligibilityCondition condition) {
        String requirement = condition.requirement() == null ? "" : condition.requirement();
        String label = condition.label();
        // requirement 里常自带「队伍人数 …」，避免渲染成「队伍人数要求：队伍人数 3–5 人」。
        if (requirement.startsWith("队伍人数 ") && label.contains("人数")) {
            requirement = requirement.substring("队伍人数 ".length());
        } else if (requirement.startsWith(label)) {
            requirement = requirement.substring(label.length());
        }
        StringBuilder line = new StringBuilder(label).append("：").append(requirement);
        if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
            line.append("（北京时间）");
        }
        if (condition.current() != null && !condition.current().isBlank()) {
            line.append("（").append(condition.current()).append("）");
        }
        if (Boolean.FALSE.equals(condition.satisfied())) {
            line.append(" —— 未满足");
        }
        return line.toString();
    }

    private String nextStep(EligibilityVerdict verdict) {
        if (verdict.canRegister()) {
            return "按页面提示在报名截止时间前提交即可；提交前请确认队伍成员与学校信息已审核通过。";
        }
        return switch (verdict.registerState() == null ? "" : verdict.registerState()) {
            case "DEADLINE_PASSED" -> "报名时间已过，平台没有补报入口；如属系统故障导致的漏报，"
                    + "请联系该届次管理员核实处理。";
            case "SCHOOL_QUOTA_FULL" -> "本校名额已用满，可联系学校管理员确认是否有名额释放或调整。";
            case "MEMBERS_INVALID" -> "请按上面的人数与学校归属要求调整队伍成员后重新提交。";
            case "NOT_INVITED", "NOT_QUALIFIED" -> "本届只接受邀请或晋级队伍报名，如认为名单有误请联系管理员。";
            case "ALREADY_REGISTERED" -> "当前队伍已有进行中或已通过的报名，不需要重复提交。";
            default -> "请按上面列出的未满足条件逐项处理后重试，或查看届次详情页。";
        };
    }

    private record Keyword(String key, List<String> words) {
    }
}

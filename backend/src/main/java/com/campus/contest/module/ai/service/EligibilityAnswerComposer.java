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
     *
     * <p>步骤：verdict 为空时返回统一兜底话术；用户明确问截止且存在截止条件时
     * 直接走截止专用回答；否则先答“平台核验结论”（优先回答用户实际问到的条件），
     * 再追加相关条件清单块，最后在结论不可报名且阻碍未被覆盖时补一句 headline，
     * 并给出下一步建议。输出为单段文本，避免流式按行切分时丢换行。</p>
     */
    public String compose(EligibilityVerdict verdict, String question) {
        // verdict 为空说明没有后端资格结论，返回统一兜底话术。
        if (verdict == null) {
            // 无法确认时引导用户查看届次详情或联系管理员。
            return "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
        }
        // 用户明确问截止且存在截止条件时，优先走截止专用回答。
        if (asksDeadline(question) && deadlineCondition(verdict) != null) {
            // 问的是「截止/补报」时，先给截止口径，不拿队伍状态这类无关原因开篇。
            return deadlineAnswer(verdict);
        }
        // 准备拼接完整回答文本。
        StringBuilder builder = new StringBuilder();
        // 生成针对用户所问条件的“平台核验结论”正文。
        String asked = askedAnswer(verdict, question);
        // 先写入结论标题和正文并补句号。
        builder.append("【平台核验结论】").append(asked).append('。');
        // 生成与问题相关的报名条件清单块。
        String block = conditionsBlock(verdict, question, asked);
        // 清单块非空时才追加，避免多余空格。
        if (!block.isBlank()) {
            // 用空格分隔结论与条件清单。
            builder.append(' ').append(block);
        }
        // 条件清单里没写到真正的阻碍时，单独补一句，避免「答了所问、却没说为什么不能报」。
        String headline = verdict.headline() == null ? "" : verdict.headline();
        // 去掉固定前缀“当前不能报名：”，得到阻碍原因核心文本。
        String headlineCore = headline.startsWith("当前不能报名：")
                ? headline.substring("当前不能报名：".length()) : headline;
        // 判断阻碍原因是否已经被条件清单或结论正文覆盖。
        boolean blockerCovered = !headlineCore.isBlank()
                && (block.contains(headlineCore) || asked.contains(headlineCore));
        // 不可报名、存在阻碍且尚未被覆盖时补充 headline 说明。
        if (!verdict.canRegister() && !headlineCore.isBlank() && !blockerCovered) {
            // 追加“另：<headline>。”避免用户只看到所问条件却不知整体阻碍。
            builder.append(" 另：").append(headline).append('。');
        }
        // 最后追加根据资格状态生成的下一步操作建议。
        builder.append(" 下一步：").append(nextStep(verdict));
        // 输出拼接完成的单段回答文本。
        return builder.toString();
    }

    /**
     * 先回答用户实际问到的那条条件（人数 / 学校认证 / 跨校 / 名额），
     * 没有指向具体条件时才回整条结论，避免「问人数却只答跨校」。
     */
    private String askedAnswer(EligibilityVerdict verdict, String question) {
        // 空问题按空串处理，避免后续文本判断出现空指针。
        String text = question == null ? "" : question;
        // 按“人数 → 学校认证 → 跨校 → 名额”的固定顺序匹配提问指向的条件，命中即返回对应表述。
        EligibilityCondition size = condition(verdict, EligibilityCondition.KEY_TEAM_SIZE);
        // 用户问到人数类关键词或“3个人够不够”式提问，且存在人数条件时给出人数回答。
        if (size != null && (containsAny(text, KEYWORDS.get(0).words()) || asksHeadcount(text))) {
            // 拼装人数要求、当前人数与是否满足的说明。
            return "你问的人数条件：" + size.requirement()
                    + (size.current() == null ? "" : "（" + size.current() + "）")
                    + "，人数这一项" + (Boolean.FALSE.equals(size.satisfied()) ? "不符合要求" : "符合要求");
        }
        // 查找学校认证条件，准备判断用户是否在问认证。
        EligibilityCondition verified = condition(verdict, EligibilityCondition.KEY_SCHOOL_VERIFIED);
        // 用户问题命中认证关键词且存在认证条件时给出认证回答。
        if (verified != null && containsAny(text, KEYWORDS.get(1).words())) {
            // 取当前认证状态文本，空值归一化为空串。
            String current = verified.current() == null ? "" : verified.current();
            // 状态非空时组装“你的账号学校认证状态：xxx”，已带“你的账号”前缀则直接使用。
            String currentText = current.isBlank()
                    ? ""
                    : "（" + (current.startsWith("你的账号") ? current : "你的账号学校认证状态：" + current) + "）";
            // 拼装认证要求、当前状态与是否满足的说明。
            return "你问的学校认证条件：" + verified.requirement() + currentText
                    + "，这一项" + (Boolean.FALSE.equals(verified.satisfied()) ? "尚未满足" : "已满足");
        }
        // 查找跨校组队条件。
        EligibilityCondition cross = condition(verdict, EligibilityCondition.KEY_CROSS_SCHOOL);
        // 用户问题命中跨校关键词且存在跨校条件时只陈述跨校规则。
        if (cross != null && containsAny(text, KEYWORDS.get(3).words())) {
            // 返回跨校组队要求文本。
            return "你问的跨校组队条件：" + cross.requirement();
        }
        // 查找学校名额条件。
        EligibilityCondition quota = condition(verdict, EligibilityCondition.KEY_SCHOOL_QUOTA);
        // 用户问题命中名额关键词且存在名额条件时返回名额要求与当前使用情况。
        if (quota != null && containsAny(text, KEYWORDS.get(4).words())) {
            // 拼装名额要求与可选的当前占用文本。
            return "你问的名额条件：" + quota.requirement()
                    + (quota.current() == null ? "" : "（" + quota.current() + "）");
        }
        // 没有指向具体条件时，直接回整条 headline 结论。
        return verdict.headline();
    }

    /** 按条件键在 verdict 的条件快照中查找对应条件，条件列表为空或不存在时返回 null。 */
    private EligibilityCondition condition(EligibilityVerdict verdict, String key) {
        // 条件列表为空说明没有条件快照，直接返回 null。
        if (verdict.conditions() == null) {
            return null;
        }
        // 线性遍历条件快照，按 key 精确匹配。
        for (EligibilityCondition item : verdict.conditions()) {
            // 找到 key 相同的条件即返回。
            if (key.equals(item.key())) {
                return item;
            }
        }
        // 遍历结束仍未命中，返回 null 表示不存在该条件。
        return null;
    }

    /** 「3个人够不够」「两个人能报吗」这类没有出现「人数」二字，但明确在问人数。 */
    private boolean asksHeadcount(String text) {
        // 文本非空且匹配“数字/中文数字 + 人”模式时视为在问人数。
        return text != null && text.matches(".*[0-9一二三四五六七八九十两]\\s*(个|名)?人.*");
    }

    /** 判断文本中是否出现词表中的任意一个关键词。 */
    private boolean containsAny(String text, List<String> words) {        for (String word : words) {
            // 文本包含任一关键词即返回 true。
            if (text.contains(word)) {
                return true;
            }
        }
        // 所有关键词都未命中返回 false。
        return false;
    }

    /**
     * 组装“报名截止 / 补报”类问题的专用回答。
     *
     * <p>先给出截止时间（北京时间），再结合截止条件是否满足与 registerState 是否为
     * DEADLINE_PASSED 判断是否已截止，明确说明截止后不受理补报且没有自助补报入口；
     * 若队伍当前仍不可报名，再补一句当前阻碍，避免只答时间不答原因。</p>
     */
    private String deadlineAnswer(EligibilityVerdict verdict) {
        // 取出截止条件，调用方已保证存在。
        EligibilityCondition deadline = deadlineCondition(verdict);
        // 条件判定不满足或状态码为 DEADLINE_PASSED 任一成立，都按“已截止”口径回答。
        boolean closed = Boolean.FALSE.equals(deadline.satisfied())
                || EligibilityVerdictBuilder.STATE_DEADLINE_PASSED.equals(verdict.registerState());
        // 准备拼接截止专用回答文本。
        StringBuilder builder = new StringBuilder();
        // 先输出平台核验的截止时间（北京时间）。
        builder.append("【平台核验结论】报名截止时间：")
                .append(deadline.requirement()).append("（北京时间）。\n");
        // 按是否已截止选择对应的口径说明。
        if (closed) {
            // 已截止：明确不再受理补报且没有自助入口。
            builder.append("报名已截止，截止后平台不再受理补报，也没有自助补报入口；");
        } else {
            // 未截止：提示仍在报名期内，并说明截止后的限制。
            builder.append("目前仍在报名期内，请在截止前提交；截止后平台不再受理补报，也没有自助补报入口；");
        }
        // 补充系统故障漏报时的线下处理路径。
        builder.append("如属系统故障导致的漏报，请联系该届次管理员核实处理。");
        // 截止口径答完后，若队伍当前还有别的阻碍，补一句说明，避免只答了时间没说为什么不能报。
        String headline = verdict.headline() == null ? "" : verdict.headline();
        // 当前不可报名且存在阻碍说明时补充当前阻碍。
        if (!verdict.canRegister() && !headline.isBlank()) {
            // 追加当前阻碍原因，避免只答时间不答原因。
            builder.append("另：你们队当前仍有一个报名阻碍——").append(headline).append('。');
        }
        // 返回截止专用回答。
        return builder.toString();
    }

    /** 判断用户问题是否在问截止、补报、过期等时间口径。 */
    private boolean asksDeadline(String question) {
        // 空问题或纯空白问题不认为在问截止。
        if (question == null || question.isBlank()) {
            return false;
        }
        // 逐个检查截止/补报类关键词。
        for (String word : List.of("截止", "补报", "补填", "过期", "错过")) {
            // 命中任一关键词即认为在问截止口径。
            if (question.contains(word)) {
                return true;
            }
        }
        // 未命中任何关键词返回 false。
        return false;
    }

    /** 从 verdict 的条件快照中取出截止条件，未生成截止条件时返回 null。 */
    private EligibilityCondition deadlineCondition(EligibilityVerdict verdict) {
        // 条件列表为空时无法取截止条件。
        if (verdict.conditions() == null) {
            return null;
        }
        // 遍历条件快照查找截止条件。
        for (EligibilityCondition condition : verdict.conditions()) {
            // 找到 KEY_DEADLINE 对应的条件即返回。
            if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
                return condition;
            }
        }
        // 未生成截止条件返回 null。
        return null;
    }

    /**
     * 条件清单块。只列出与问题相关（或与阻塞原因相关）的条件；
     * 已经出现在模型回答里的条件不重复列出。
     */
    public String conditionsBlock(EligibilityVerdict verdict, String question, String existingAnswer) {
        // 无结论、无条件快照或条件列表为空时返回空串。
        if (verdict == null || verdict.conditions() == null || verdict.conditions().isEmpty()) {
            return "";
        }
        // 计算本次需要展示的条件键集合。
        Set<String> targets = targetKeys(verdict, question);
        // 已有回答为空时归一化为空串，避免后续判空。
        String answer = existingAnswer == null ? "" : existingAnswer;
        // 收集需要输出的条件行。
        List<String> lines = new ArrayList<>();
        // 遍历全部条件，仅保留目标条件且模型尚未提到的。
        for (EligibilityCondition condition : verdict.conditions()) {
            // 不在目标集合内的条件直接跳过。
            if (!targets.contains(condition.key())) {
                continue;
            }
            // 模型回答已经提到完整要求的条件不重复列出。
            if (alreadyMentioned(condition, answer)) {
                continue;
            }
            // 把条件渲染成一行清单项。
            lines.add("- " + render(condition));
        }
        // 没有任何可列条件时返回空串。
        if (lines.isEmpty()) {
            return "";
        }
        // 单行输出：流式按行切分 delta 会吃掉换行，用「；」和序号保证粘起来也读得通。
        return "本届报名条件：" + String.join("；", lines) + "。";
    }

    /**
     * 计算本次需要列出的条件键集合。
     *
     * <p>命中关键词时只保留问题指向的条件键，并额外补充当前 registerState 对应的
     * 条件键；一个问题都没命中时视为泛问“能不能报名”，返回本届全部条件键。</p>
     */
    private Set<String> targetKeys(EligibilityVerdict verdict, String question) {
        // 空问题按空串处理，避免后续文本判断出现空指针。
        String text = question == null ? "" : question;
        // 用 LinkedHashSet 记录命中的条件键并保持插入顺序。
        Set<String> keys = new LinkedHashSet<>();
        // 遍历关键词分组，识别问题指向哪些条件。
        for (Keyword keyword : KEYWORDS) {
            // 逐个检查该条件对应的关键词。
            for (String word : keyword.words()) {
                // 问题包含关键词则记录该条件键。
                if (text.contains(word)) {
                    keys.add(keyword.key());
                    // 同一条件命中一个关键词即可跳出内层循环。
                    break;
                }
            }
        }
        if (keys.isEmpty()) {
            // 用户只问「能不能报名」，没有指向具体条件：把本届条件全列出来。
            verdict.conditions().forEach(condition -> keys.add(condition.key()));
            return keys;
        }
        // 根据当前 registerState 映射到最相关的条件键。
        String stateKey = stateKey(verdict.registerState());
        // 有对应状态条件时补充进目标集合。
        if (stateKey != null) {
            keys.add(stateKey);
        }
        return keys;
    }

    /** 把后端 registerState 枚举映射到最相关的条件键，未覆盖的状态返回 null。 */
    private String stateKey(String registerState) {
        // 状态为空时无映射，返回 null。
        if (registerState == null) {
            return null;
        }
        // 按报名状态码映射到最需要展示的条件键，未覆盖状态返回 null。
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
        // 回答为空时不认为已经提过该条件。
        if (answer == null || answer.isBlank()) {
            return false;
        }
        // 取条件的完整要求文本。
        String requirement = condition.requirement();
        // 要求文本为空时无法判断“提过”，返回 false。
        if (requirement == null || requirement.isBlank()) {
            return false;
        }
        // 仅当回答包含完整要求文本时才认为模型已经提过。
        return answer.contains(requirement);
    }

    /**
     * 把单条条件渲染成一行可读文本。
     *
     * <p>先去掉 requirement 中与 label 重复的前缀，再追加北京时间标注（仅截止条件）、
     * 当前值与“未满足”标记，保证流式拼接后仍是一句通顺的话。</p>
     */
    private String render(EligibilityCondition condition) {
        // 要求文本为空时归一化为空串。
        String requirement = condition.requirement() == null ? "" : condition.requirement();
        // 取条件标签，用于拼接文本与去重前缀。
        String label = condition.label();
        // requirement 里常自带「队伍人数 …」，避免渲染成「队伍人数要求：队伍人数 3–5 人」。
        if (requirement.startsWith("队伍人数 ") && label.contains("人数")) {
            requirement = requirement.substring("队伍人数 ".length());
        } else if (requirement.startsWith(label)) {
            // 其他条件若以 label 开头，也去掉重复前缀。
            requirement = requirement.substring(label.length());
        }
        // 以“标签：要求”作为行主体。
        StringBuilder line = new StringBuilder(label).append("：").append(requirement);
        // 截止条件补上“（北京时间）”标注。
        if (EligibilityCondition.KEY_DEADLINE.equals(condition.key())) {
            line.append("（北京时间）");
        }
        // 有当前值且非空时用括号追加在末尾。
        if (condition.current() != null && !condition.current().isBlank()) {
            line.append("（").append(condition.current()).append("）");
        }
        // 条件明确不满足时追加“未满足”标记。
        if (Boolean.FALSE.equals(condition.satisfied())) {
            line.append(" —— 未满足");
        }
        // 返回渲染后的单行文本。
        return line.toString();
    }

    /**
     * 根据资格结论与 registerState 给出下一步操作建议。
     *
     * <p>可报名时提示按页面提交并确认成员与学校信息；不可报名时按状态码分别给出
     * 补报、名额、成员调整、邀请资格、重复报名等对应指引，未知状态落到通用提示。</p>
     */
    private String nextStep(EligibilityVerdict verdict) {
        // 当前可以报名时给出提交前的确认事项。
        if (verdict.canRegister()) {
            return "按页面提示在报名截止时间前提交即可；提交前请确认队伍成员与学校信息已审核通过。";
        }
        // 按报名状态码分别给出对应的下一步指引，未知状态落到默认提示。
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

    /** 条件键与触发该条件的关键词列表的对应关系，用于从问题中识别用户关注的条件。 */
    private record Keyword(String key, List<String> words) {
    }
}

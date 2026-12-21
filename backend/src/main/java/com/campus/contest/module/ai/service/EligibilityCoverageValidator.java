package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.ModelSegment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 资格覆盖校验唯一实现：确保回答覆盖 checkCanRegister 的事实键，且模型解释
 * 不与后端 verdict 冲突。
 */
@Component
public class EligibilityCoverageValidator {

    private static final Pattern NEGATIVE_CONCLUSION = Pattern.compile(
            "(不能|不可以|无法|不得|不符合).{0,8}(报名|报)"
    );
    private static final Pattern POSITIVE_CONCLUSION = Pattern.compile(
            "(可以|能够|能|符合).{0,8}(报名|报)"
    );
    /**
     * 否定词先剔除，避免把“不能报名”里的“能报名”误判成肯定结论。
     *
     * <p>“才能报名”“需审核通过后才能报名”是条件式表述，不是肯定结论；不剔除会让
     * 资格条件清单里的一句“审核通过后才能报名”被判成与 verdict 冲突并整段丢弃。</p>
     */
    private static final Pattern NEGATION_WORDS = Pattern.compile(
            "(不能|不可以|无法|不得|不符合|不可|未能|未通过|未|才能|才可以)"
    );

    /**
     * 校验模型输出是否覆盖后端资格事实、且未与结论冲突。
     *
     * <p>覆盖判定分两层：一是后端注入的 facts 必须包含 can_register、register_state
     * 以及每个 blocking_reason 文本；二是模型实际输出的 DB 类 segment 必须通过
     * {@code factKeys} 声明引用了 can_register、register_state，不可报名时还必须引用
     * blocking_reasons。只依赖后端 facts 不足以判定覆盖，因为结论必须由模型正文承担。</p>
     *
     * <p>冲突判定：逐个检查 segment 文本是否与 verdict 结论相反，命中则记录其下标。
     * 返回值中 missingFactKeys 为空且 conflictingSegmentIndexes 为空时 covered 才为 true。</p>
     */
    public CoverageResult validate(
            EligibilityVerdict verdict,
            Map<String, Object> facts,
            List<ModelSegment> segments
    ) {
        // 第一层：后端 facts 必须包含基础事实键，缺失即记为未覆盖。
        Set<String> missing = new LinkedHashSet<>();
        // 检查 facts 是否缺少 can_register 键。
        if (facts == null || !facts.containsKey(EligibilityVerdictBuilder.FACT_CAN_REGISTER)) {
            // 缺失则记入未覆盖集合。
            missing.add(EligibilityVerdictBuilder.FACT_CAN_REGISTER);
        }
        // 检查 facts 是否缺少 register_state 键。
        if (facts == null || !facts.containsKey(EligibilityVerdictBuilder.FACT_REGISTER_STATE)) {
            // 缺失则记入未覆盖集合。
            missing.add(EligibilityVerdictBuilder.FACT_REGISTER_STATE);
        }
        // 每个阻塞原因都必须以文本形式出现在 facts 的 blocking_reasons 中，否则视为遗漏。
        if (verdict != null && verdict.blockingReasons() != null) {
            // 取出 blocking_reasons 对应的值，facts 为空时按 null 处理。
            Object reasons = facts == null
                    ? null
                    : facts.get(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS);
            // 把 reasons 统一转成字符串便于包含判断，null 时用空串。
            String reasonText = reasons == null ? "" : String.valueOf(reasons);
            // 逐条检查阻塞原因是否出现在文本中。
            for (String reason : verdict.blockingReasons()) {
                // 文本不包含该原因说明 facts 遗漏了它。
                if (!reasonText.contains(reason)) {
                    missing.add(reason);
                }
            }
        }
        // 逐个 segment 检查是否与确定性结论相反，记录冲突下标供上层剔除或降级。
        List<Integer> conflicts = new ArrayList<>();
        // 仅在 segments 非空时遍历校验。
        if (segments != null) {
            // 按下标遍历每个模型输出片段。
            for (int index = 0; index < segments.size(); index++) {
                // 片段文本与结论冲突时记录其下标。
                if (conflictsWithVerdict(verdict, segments.get(index).text())) {
                    conflicts.add(index);
                }
            }
        }
        // 结论覆盖必须由模型实际输出的 segment 承担，不能只看后端自己注入的 facts。
        Set<String> modelFactKeys = new LinkedHashSet<>();
        // 遍历 segments 收集 DB 类片段声明引用的事实键。
        if (segments != null) {
            // 逐个片段检查类型与 factKeys 是否齐全。
            for (com.campus.contest.ai.guard.ModelSegment segment : segments) {
                // 只统计 DB 类且带 factKeys 的片段。
                if ("DB".equals(segment.kind()) && segment.factKeys() != null) {
                    modelFactKeys.addAll(segment.factKeys());
                }
            }
        }
        // 模型正文未声明引用 can_register 时记为未覆盖。
        if (!modelFactKeys.contains(EligibilityVerdictBuilder.FACT_CAN_REGISTER)) {
            missing.add(EligibilityVerdictBuilder.FACT_CAN_REGISTER);
        }
        // 模型正文未声明引用 register_state 时记为未覆盖。
        if (!modelFactKeys.contains(EligibilityVerdictBuilder.FACT_REGISTER_STATE)) {
            missing.add(EligibilityVerdictBuilder.FACT_REGISTER_STATE);
        }
        // 不可报名且存在阻塞原因时，模型还必须引用 blocking_reasons。
        if (verdict != null && !verdict.canRegister()
                && verdict.blockingReasons() != null && !verdict.blockingReasons().isEmpty()
                && !modelFactKeys.contains(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS)) {
            missing.add(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS);
        }
        // 汇总覆盖结果：missing 为空才算 covered，并带上缺失键与冲突下标。
        return new CoverageResult(missing.isEmpty(), List.copyOf(missing), conflicts);
    }

    /**
     * 判断一段模型输出文本是否与确定性结论冲突。
     *
     * <p>先匹配否定式结论（不能/不可以/无法…报名），再把否定词与条件式词剔除后匹配
     * 肯定式结论（可以/能/符合…报名）。同一段同时命中否定与肯定视为冲突；否则
     * verdict 可报名时出现否定句即冲突，不可报名时出现肯定句即冲突。verdict 或文本
     * 为空时不构成冲突。</p>
     */
    public boolean conflictsWithVerdict(EligibilityVerdict verdict, String text) {
        // verdict 或文本为空时不构成冲突。
        if (verdict == null || text == null || text.isBlank()) {
            return false;
        }
        // 先匹配否定式结论（不能/不可以…报名）。
        boolean negative = NEGATIVE_CONCLUSION.matcher(text).find();
        // 剔除否定词与条件式词后再匹配肯定式结论，避免误判。
        String withoutNegation = NEGATION_WORDS.matcher(text).replaceAll("");
        // 判断剔除否定词后的文本是否含肯定式结论。
        boolean positive = POSITIVE_CONCLUSION.matcher(withoutNegation).find();
        // 同一句同时出现否定与肯定时直接视为冲突。
        if (negative && positive) {
            // 同一句里同时出现“能报名”和“不能报名”视为冲突，不能因为双向命中而放行。
            return true;
        }
        // verdict 可报名时出现否定结论即冲突。
        if (verdict.canRegister()) {
            return negative;
        }
        // verdict 不可报名时出现肯定结论即冲突。
        return positive;
    }

    /**
     * 资格覆盖校验结果。
     *
     * @param covered                   是否完全覆盖且无冲突
     * @param missingFactKeys           未覆盖的事实键或阻塞原因文本
     * @param conflictingSegmentIndexes 与结论冲突的 segment 下标列表
     */
    public record CoverageResult(
            boolean covered,
            List<String> missingFactKeys,
            List<Integer> conflictingSegmentIndexes
    ) {
    }
}

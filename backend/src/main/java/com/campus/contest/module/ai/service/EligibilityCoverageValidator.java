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

    public CoverageResult validate(
            EligibilityVerdict verdict,
            Map<String, Object> facts,
            List<ModelSegment> segments
    ) {
        Set<String> missing = new LinkedHashSet<>();
        if (facts == null || !facts.containsKey(EligibilityVerdictBuilder.FACT_CAN_REGISTER)) {
            missing.add(EligibilityVerdictBuilder.FACT_CAN_REGISTER);
        }
        if (facts == null || !facts.containsKey(EligibilityVerdictBuilder.FACT_REGISTER_STATE)) {
            missing.add(EligibilityVerdictBuilder.FACT_REGISTER_STATE);
        }
        if (verdict != null && verdict.blockingReasons() != null) {
            Object reasons = facts == null
                    ? null
                    : facts.get(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS);
            String reasonText = reasons == null ? "" : String.valueOf(reasons);
            for (String reason : verdict.blockingReasons()) {
                if (!reasonText.contains(reason)) {
                    missing.add(reason);
                }
            }
        }
        List<Integer> conflicts = new ArrayList<>();
        if (segments != null) {
            for (int index = 0; index < segments.size(); index++) {
                if (conflictsWithVerdict(verdict, segments.get(index).text())) {
                    conflicts.add(index);
                }
            }
        }
        // 结论覆盖必须由模型实际输出的 segment 承担，不能只看后端自己注入的 facts。
        Set<String> modelFactKeys = new LinkedHashSet<>();
        if (segments != null) {
            for (com.campus.contest.ai.guard.ModelSegment segment : segments) {
                if ("DB".equals(segment.kind()) && segment.factKeys() != null) {
                    modelFactKeys.addAll(segment.factKeys());
                }
            }
        }
        if (!modelFactKeys.contains(EligibilityVerdictBuilder.FACT_CAN_REGISTER)) {
            missing.add(EligibilityVerdictBuilder.FACT_CAN_REGISTER);
        }
        if (!modelFactKeys.contains(EligibilityVerdictBuilder.FACT_REGISTER_STATE)) {
            missing.add(EligibilityVerdictBuilder.FACT_REGISTER_STATE);
        }
        if (verdict != null && !verdict.canRegister()
                && verdict.blockingReasons() != null && !verdict.blockingReasons().isEmpty()
                && !modelFactKeys.contains(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS)) {
            missing.add(EligibilityVerdictBuilder.FACT_BLOCKING_REASONS);
        }
        return new CoverageResult(missing.isEmpty(), List.copyOf(missing), conflicts);
    }

    public boolean conflictsWithVerdict(EligibilityVerdict verdict, String text) {
        if (verdict == null || text == null || text.isBlank()) {
            return false;
        }
        boolean negative = NEGATIVE_CONCLUSION.matcher(text).find();
        String withoutNegation = NEGATION_WORDS.matcher(text).replaceAll("");
        boolean positive = POSITIVE_CONCLUSION.matcher(withoutNegation).find();
        if (negative && positive) {
            // 同一句里同时出现“能报名”和“不能报名”视为冲突，不能因为双向命中而放行。
            return true;
        }
        if (verdict.canRegister()) {
            return negative;
        }
        return positive;
    }

    public record CoverageResult(
            boolean covered,
            List<String> missingFactKeys,
            List<Integer> conflictingSegmentIndexes
    ) {
    }
}

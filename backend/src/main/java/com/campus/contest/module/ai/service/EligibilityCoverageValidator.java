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
        return new CoverageResult(missing.isEmpty(), List.copyOf(missing), conflicts);
    }

    public boolean conflictsWithVerdict(EligibilityVerdict verdict, String text) {
        if (verdict == null || text == null || text.isBlank()) {
            return false;
        }
        boolean negative = NEGATIVE_CONCLUSION.matcher(text).find();
        boolean positive = POSITIVE_CONCLUSION.matcher(text).find();
        if (verdict.canRegister()) {
            return negative && !text.contains("不能报名的其他条件");
        }
        return positive && !negative;
    }

    public record CoverageResult(
            boolean covered,
            List<String> missingFactKeys,
            List<Integer> conflictingSegmentIndexes
    ) {
    }
}

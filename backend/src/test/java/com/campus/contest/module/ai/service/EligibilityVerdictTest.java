package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.ModelSegment;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EligibilityVerdictTest {

    private final EligibilityVerdictBuilder builder = new EligibilityVerdictBuilder();
    private final EligibilityCoverageValidator validator = new EligibilityCoverageValidator();

    @Test
    void builds_deterministic_blocked_headline_and_facts() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "SCHOOL_QUOTA_FULL", "学校名额已满",
                        null, 11L, 2L, 3, 3),
                "2026-12-16T10:00:00+08:00"
        );
        assertThat(verdict.canRegister()).isFalse();
        assertThat(verdict.headline()).isEqualTo("当前不能报名：学校名额已满");
        assertThat(verdict.blockingReasons()).containsExactly("SCHOOL_QUOTA_FULL");
        Map<String, Object> facts = builder.facts(verdict);
        assertThat(facts).containsEntry("can_register", false);
        assertThat(facts).containsEntry("register_state", "SCHOOL_QUOTA_FULL");
    }

    @Test
    void builds_allowed_headline() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(true, "ALLOW", null,
                        null, 11L, 2L, 3, 1),
                "2026-12-16T10:00:00+08:00"
        );
        assertThat(verdict.canRegister()).isTrue();
        assertThat(verdict.headline()).isEqualTo("当前可以报名");
        assertThat(verdict.blockingReasons()).isEmpty();
    }

    @Test
    void coverage_validator_reports_missing_fact_keys() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "TEAM_SIZE_INVALID", "队伍人数不符合要求",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        EligibilityCoverageValidator.CoverageResult result = validator.validate(
                verdict,
                Map.of("can_register", false),
                List.of(new ModelSegment("DB", "队伍人数不符合要求。", List.of(), List.of("can_register")))
        );
        assertThat(result.covered()).isFalse();
        assertThat(result.missingFactKeys()).contains("register_state", "TEAM_SIZE_INVALID");
    }

    @Test
    void coverage_validator_detects_conflicting_conclusion() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        EligibilityCoverageValidator.CoverageResult result = validator.validate(
                verdict,
                builder.facts(verdict),
                List.of(new ModelSegment("DB", "你们现在可以报名。", List.of(),
                        List.of("can_register", "register_state", "blocking_reasons")))
        );
        assertThat(result.covered()).isTrue();
        assertThat(result.conflictingSegmentIndexes()).containsExactly(0);
    }

    @Test
    void coverage_validator_requires_blocking_reasons_when_not_allowed() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "SCHOOL_QUOTA_FULL", "学校名额已满",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        EligibilityCoverageValidator.CoverageResult result = validator.validate(
                verdict,
                builder.facts(verdict),
                List.of(new ModelSegment("DB", "当前不能报名，请按页面提示完善条件。", List.of(),
                        List.of("can_register", "register_state")))
        );
        assertThat(result.covered()).isFalse();
        assertThat(result.missingFactKeys()).contains("blocking_reasons");
    }

    @Test
    void coverage_validator_treats_both_positive_and_negative_as_conflict() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        EligibilityCoverageValidator.CoverageResult result = validator.validate(
                verdict,
                builder.facts(verdict),
                List.of(new ModelSegment("DB", "你们可以报名，但当前不能报名。", List.of(),
                        List.of("can_register", "register_state", "blocking_reasons")))
        );
        assertThat(result.conflictingSegmentIndexes()).containsExactly(0);
    }

    @Test
    void coverage_validator_requires_model_segments_to_cover_conclusion() {
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(true, "ALLOW", null,
                        null, 11L, 2L, 3, 1),
                "2026-12-16T10:00:00+08:00"
        );
        EligibilityCoverageValidator.CoverageResult result = validator.validate(
                verdict,
                builder.facts(verdict),
                List.of(new ModelSegment("TRANSITION", "请查看页面提示。", List.of(), List.of()))
        );
        assertThat(result.covered()).isFalse();
        assertThat(result.missingFactKeys()).contains("can_register", "register_state");
    }
}

package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.GuardResult;
import com.campus.contest.ai.guard.ModelSegment;
import com.campus.contest.module.knowledge.model.RetrievedChunk;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OutputCitationGuardTest {

    private final OutputCitationGuard guard = new OutputCitationGuard(new EligibilityCoverageValidator());

    private final List<RetrievedChunk> chunks = List.of(
            new RetrievedChunk("c1", "doc-1#v1#1", "报名章程", 1, "第一章", 1,
                    "报名截止时间为 2027 年 1 月 14 日 23:59。", 0.9, "2026-09-01T00:00:00"),
            new RetrievedChunk("c2", "doc-1#v1#2", "报名章程", 1, "第二章", 2,
                    "每队不超过 5 人。", 0.8, "2026-09-01T00:00:00")
    );

    @Test
    void drops_invalid_doc_and_keeps_valid_with_citation() {
        List<ModelSegment> segments = List.of(
                new ModelSegment("DOC", "报名截止时间为 2027 年 1 月 14 日 23:59。", List.of("c1"), List.of()),
                new ModelSegment("DOC", "未命中的引用。", List.of("c9"), List.of()),
                new ModelSegment("DB", "你所在学校名额还剩 2 个。", List.of(), List.of("quota_remaining")),
                new ModelSegment("TRANSITION", "建议提前准备材料。", List.of(), List.of())
        );
        GuardResult result = guard.guard(segments, chunks, Map.of("quota_remaining", 2), null, false);
        assertThat(result.answer()).contains("报名截止时间").contains("[1]").contains("名额还剩 2 个");
        assertThat(result.citations()).hasSize(1);
        assertThat(result.citations().get(0).chunkId()).isEqualTo("doc-1#v1#1");
        assertThat(result.stats().doc()).isEqualTo(1);
        assertThat(result.stats().db()).isEqualTo(1);
        assertThat(result.stats().dropped()).isEqualTo(1);
        assertThat(result.stats().refused()).isFalse();
    }

    @Test
    void drops_fact_segment_with_unsupported_number() {
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "你所在学校名额还剩 5 个。", List.of(), List.of("quota_remaining")),
                new ModelSegment("DOC", "每队不超过 5 人。", List.of("c2"), List.of())
        );
        GuardResult result = guard.guard(segments, chunks, Map.of("quota_remaining", 2), null, false);
        assertThat(result.answer()).doesNotContain("还剩 5 个");
        assertThat(result.answer()).contains("每队不超过 5 人");
        assertThat(result.stats().dropped()).isEqualTo(1);
    }

    @Test
    void drops_transition_with_digits_or_conclusion_words() {
        List<ModelSegment> segments = List.of(
                new ModelSegment("TRANSITION", "截止时间是明天。", List.of(), List.of()),
                new ModelSegment("TRANSITION", "你必须先完成报名。", List.of(), List.of()),
                new ModelSegment("TRANSITION", "请按以下步骤操作。", List.of(), List.of())
        );
        GuardResult result = guard.guard(segments, chunks, Map.of(), null, false);
        assertThat(result.answer()).isEqualTo("请按以下步骤操作。");
        assertThat(result.stats().dropped()).isEqualTo(2);
    }

    @Test
    void refused_when_majority_fact_segments_dropped() {
        List<ModelSegment> segments = List.of(
                new ModelSegment("DOC", "无效引用一。", List.of("c9"), List.of()),
                new ModelSegment("DOC", "无效引用二。", List.of("c8"), List.of()),
                new ModelSegment("DOC", "有效引用。", List.of("c2"), List.of())
        );
        GuardResult result = guard.guard(segments, chunks, Map.of(), null, false);
        assertThat(result.stats().refused()).isTrue();
    }

    @Test
    void drops_db_segment_claiming_deliverable_absent_from_facts() {
        Map<String, Object> facts = Map.of("materials", List.of(
                Map.of("material_name", "项目报告"),
                Map.of("material_name", "演示视频链接"),
                Map.of("material_name", "源代码归档")
        ));
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "每队必须提交论文。", List.of(), List.of("materials")),
                new ModelSegment("DB", "本届要求提交项目报告和源代码归档。", List.of(), List.of("materials"))
        );
        GuardResult result = guard.guard(segments, chunks, facts, null, false);
        assertThat(result.answer()).doesNotContain("论文");
        assertThat(result.answer()).contains("项目报告").contains("源代码归档");
        assertThat(result.stats().dropped()).isEqualTo(1);
    }

    @Test
    void db_segment_time_is_rewritten_to_user_readable_text() {
        Map<String, Object> facts = Map.of("register_deadline", "2027-01-15T23:59+08:00");
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "报名截止时间是2027-01-15T23:59+08:00。", List.of(),
                        List.of("register_deadline"))
        );
        GuardResult result = guard.guard(segments, chunks, facts, null, false);
        assertThat(result.answer()).contains("2027年1月15日 23:59");
        assertThat(result.answer()).doesNotContain("T23:59").doesNotContain("+08:00");
        assertThat(result.stats().db()).isEqualTo(1);
    }

    @Test
    void rewrites_internal_field_names_and_technical_phrases_before_output() {
        Map<String, Object> facts = Map.of(
                "min_team_size", 3,
                "register_deadline", "2027-01-15T23:59+08:00"
        );
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB",
                        "根据数据库事实，min_team_size 要求至少 3 人，register_deadline 是 2027-01-15T23:59+08:00。",
                        List.of(),
                        List.of("min_team_size", "register_deadline"))
        );

        GuardResult result = guard.guard(segments, chunks, facts, null, false);

        assertThat(result.answer())
                .contains("平台信息")
                .contains("最少人数")
                .contains("报名截止时间")
                .contains("2027年1月15日 23:59")
                .doesNotContain("数据库事实")
                .doesNotContain("min_team_size")
                .doesNotContain("register_deadline")
                .doesNotContain("T23:59");
    }

    @Test
    void eligibility_conflict_is_dropped_and_refuses_when_all_dropped() {
        EligibilityVerdictBuilder builder = new EligibilityVerdictBuilder();
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        Map<String, Object> facts = builder.facts(verdict);
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "你们现在可以报名。", List.of(), List.of("can_register"))
        );
        GuardResult result = guard.guard(segments, chunks, facts, verdict, true);
        assertThat(result.stats().conflictDropped()).isEqualTo(1);
        assertThat(result.stats().refused()).isTrue();
        assertThat(result.answer()).isEmpty();
    }

    @Test
    void eligibility_consistent_sentence_is_kept() {
        EligibilityVerdictBuilder builder = new EligibilityVerdictBuilder();
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        Map<String, Object> facts = builder.facts(verdict);
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "当前不能报名，原因是报名已截止。", List.of(),
                        List.of("can_register", "register_state", "blocking_reasons")),
                new ModelSegment("DOC", "报名截止时间为 2027 年 1 月 14 日 23:59。", List.of("c1"), List.of())
        );
        GuardResult result = guard.guard(segments, chunks, facts, verdict, true);
        assertThat(result.stats().conflictDropped()).isZero();
        assertThat(result.stats().eligibilityCovered()).isTrue();
        assertThat(result.stats().refused()).isFalse();
        assertThat(result.answer()).contains("当前不能报名").contains("[1]");
    }

    @Test
    void condition_phrase_after_approval_is_not_a_conflict() {
        EligibilityVerdictBuilder builder = new EligibilityVerdictBuilder();
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                "2026-12-16T10:00:00+08:00"
        );
        Map<String, Object> facts = builder.facts(verdict);
        // 条件清单里的「审核通过后才能报名」是条件式表述，不能被判成与 verdict 冲突。
        List<ModelSegment> segments = List.of(
                new ModelSegment("DB", "当前不能报名：报名已截止。学校认证：审核通过后才能报名。", List.of(),
                        List.of("can_register", "register_state", "blocking_reasons"))
        );
        GuardResult result = guard.guard(segments, chunks, facts, verdict, true);
        assertThat(result.stats().conflictDropped()).isZero();
        assertThat(result.stats().db()).isEqualTo(1);
        assertThat(result.stats().eligibilityCovered()).isTrue();
        assertThat(result.stats().refused()).isFalse();
    }}

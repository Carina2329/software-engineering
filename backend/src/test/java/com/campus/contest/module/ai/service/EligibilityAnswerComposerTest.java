package com.campus.contest.module.ai.service;

import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E01/E05/E09/E11 复核后的回归：资格回答必须落到具体条件，
 * 不能只回一句「不能报名：不允许跨校组队」，也不能把无关条件整段罗列。
 */
class EligibilityAnswerComposerTest {

    private final EligibilityVerdictBuilder builder = new EligibilityVerdictBuilder();
    private final EligibilityAnswerComposer composer = new EligibilityAnswerComposer();

    private EligibilityVerdict blockedByCrossSchool() {
        // 与评测 fixture 一致：3–5 人、不允许跨校、截止 2027-01-15 23:59、当前 3 人、学校已认证。
        EditionRuleFacts rule = new EditionRuleFacts(
                3, 5, false, "2027年1月15日 23:59", 3, "VERIFIED", true
        );
        return builder.build(
                new RegistrationEligibilityResult(
                        false, "MEMBERS_INVALID", "本届比赛不允许跨校组队",
                        null, 11L, 2L, 5, 2),
                rule,
                "2026-12-20T10:00:00+08:00"
        );
    }

    private EligibilityVerdict deadlinePassed() {
        EditionRuleFacts rule = new EditionRuleFacts(
                3, 5, false, "2027年1月15日 23:59", 3, "VERIFIED", false
        );
        return builder.build(
                new RegistrationEligibilityResult(
                        false, "DEADLINE_PASSED", "报名已截止",
                        null, null, null, null, null),
                rule,
                "2026-12-20T10:00:00+08:00"
        );
    }

    @Test
    void verdict_exposes_each_registration_condition() {
        EligibilityVerdict verdict = blockedByCrossSchool();
        assertThat(verdict.conditions())
                .extracting(EligibilityCondition::key)
                .containsExactly(
                        EligibilityCondition.KEY_TEAM_SIZE,
                        EligibilityCondition.KEY_CROSS_SCHOOL,
                        EligibilityCondition.KEY_SCHOOL_VERIFIED,
                        EligibilityCondition.KEY_DEADLINE,
                        EligibilityCondition.KEY_SCHOOL_QUOTA
                );
        EligibilityCondition teamSize = verdict.conditions().get(0);
        assertThat(teamSize.requirement()).isEqualTo("队伍人数 3–5 人");
        assertThat(teamSize.current()).isEqualTo("你队当前 3 人");
        assertThat(teamSize.satisfied()).isTrue();
        EligibilityCondition school = verdict.conditions().get(2);
        assertThat(school.satisfied()).isTrue();
        EligibilityCondition deadline = verdict.conditions().get(3);
        assertThat(deadline.requirement()).isEqualTo("2027年1月15日 23:59");
        assertThat(deadline.satisfied()).isTrue();
    }

    @Test
    void facts_carry_conditions_and_readable_deadline() {
        Map<String, Object> facts = builder.facts(blockedByCrossSchool());
        assertThat(facts).containsEntry("register_deadline", "2027年1月15日 23:59");
        assertThat(facts).containsEntry("team_member_count", "你队当前 3 人");
        assertThat((List<?>) facts.get("requirement_conditions"))
                .anySatisfy(line -> assertThat(String.valueOf(line)).contains("队伍人数要求"))
                .anySatisfy(line -> assertThat(String.valueOf(line)).contains("学校认证"))
                .anySatisfy(line -> assertThat(String.valueOf(line)).contains("报名截止"));
    }

    @Test
    void general_eligibility_question_lists_all_conditions() {
        // E01「我们队能不能报名？」：不能只回一条跨校原因。
        String answer = composer.compose(blockedByCrossSchool(), "我们队能不能报名？");
        assertThat(answer)
                .contains("当前不能报名：本届比赛不允许跨校组队")
                .contains("队伍人数要求：3–5 人")
                .contains("学校认证")
                .contains("报名截止：2027年1月15日 23:59（北京时间）")
                .contains("下一步：");
    }

    @Test
    void raw_register_state_code_never_leaks_into_answer() {
        // E01 复核发现模型会照抄 MEMBERS_INVALID：结论里必须是中文原因。
        EditionRuleFacts rule = new EditionRuleFacts(
                3, 5, false, "2027年1月15日 23:59", 3, "VERIFIED", true
        );
        EligibilityVerdict verdict = builder.build(
                new RegistrationEligibilityResult(false, "MEMBERS_INVALID", "MEMBERS_INVALID",
                        null, 11L, 2L, 5, 2),
                rule,
                "2026-12-20T10:00:00+08:00"
        );
        assertThat(verdict.headline()).doesNotContain("MEMBERS_INVALID").contains("队伍成员不符合要求");
        assertThat(composer.compose(verdict, "我们队能不能报名？")).doesNotContain("MEMBERS_INVALID");
        assertThat(String.valueOf(builder.facts(verdict).get("blocking_reason_text")))
                .doesNotContain("MEMBERS_INVALID");
    }

    @Test
    void team_size_question_is_answered_with_team_size_condition() {
        // E05「我们队3个人够不够报名？」：先答人数，不要拿跨校开篇。
        String answer = composer.compose(blockedByCrossSchool(), "我们队3个人够不够报名？");
        assertThat(answer)
                .startsWith("【平台核验结论】你问的人数条件")
                .contains("3–5 人")
                .contains("人数这一项");
    }

    @Test
    void school_verification_question_is_answered_with_verification_condition() {
        // E09「学校还没认证能报名吗？」：先答认证状态。
        String answer = composer.compose(blockedByCrossSchool(), "学校还没认证能报名吗？");
        assertThat(answer)
                .startsWith("【平台核验结论】你问的学校认证条件")
                .contains("VERIFIED");
    }

    @Test
    void deadline_question_answers_retroactive_registration_and_skips_unrelated_conditions() {
        // E11「报名截止后还能补报吗？」：先给截止口径与补报结论，不罗列名额等无关条件。
        String answer = composer.compose(deadlinePassed(), "报名截止后还能补报吗？");
        assertThat(answer)
                .contains("报名截止时间：2027年1月15日 23:59（北京时间）")
                .contains("不再受理补报")
                .contains("没有自助补报入口")
                .doesNotContain("本校报名名额")
                .doesNotContain("跨校");
    }

    @Test
    void deadline_question_before_deadline_still_leads_with_deadline_rule() {
        // 截止时间还没到，问的仍是「截止后能不能补报」，答案要先讲截止口径。
        String answer = composer.compose(blockedByCrossSchool(), "报名截止后还能补报吗？");
        assertThat(answer)
                .startsWith("【平台核验结论】报名截止时间：2027年1月15日 23:59")
                .contains("目前仍在报名期内")
                .contains("不再受理补报");
    }

    @Test
    void conditions_block_does_not_repeat_conditions_model_already_mentioned() {
        EligibilityVerdict verdict = blockedByCrossSchool();
        // 只有完整写出要求（含区间）才不重复；只说「3 人符合人数要求」不算已经答到区间。
        String existing = "你们队当前 3 人符合人数要求（队伍人数 3–5 人），但不能报名：本届不允许跨校组队。";
        String block = composer.conditionsBlock(verdict, "我们队能不能报名？", existing);
        assertThat(block).doesNotContain("队伍人数要求");
        assertThat(block).doesNotContain("跨校组队：");
        assertThat(block).contains("学校认证").contains("报名截止");
    }
}

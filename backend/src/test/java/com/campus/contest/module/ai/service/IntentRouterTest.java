package com.campus.contest.module.ai.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IntentRouterTest {

    private final IntentRouter router = new IntentRouter();

    @Test
    void routes_eligibility_questions() {
        assertThat(router.route("我们队现在能不能报名？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("帮我看看报名资格")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("为什么学校显示名额已满？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("我们队3个人够不够报名？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("我没有加入队伍能报名吗？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("学校还没认证能报名吗？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("报名截止后还能补报吗？")).isEqualTo(AiIntent.ELIGIBILITY);
    }

    @Test
    void routes_status_time_material_and_rule() {
        assertThat(router.route("我的报名状态到哪一步了")).isEqualTo(AiIntent.MY_STATUS);
        assertThat(router.route("报名什么时候截止")).isEqualTo(AiIntent.TIME_SCHEDULE);
        assertThat(router.route("需要提交什么材料")).isEqualTo(AiIntent.MATERIAL_REQUIREMENT);
        assertThat(router.route("这个比赛的章程怎么写的")).isEqualTo(AiIntent.RULE_QA);
    }

    @Test
    void refuses_out_of_scope() {
        assertThat(router.route("帮我预测一下能拿几等奖")).isEqualTo(AiIntent.OUT_OF_SCOPE);
        assertThat(router.route("写一篇作品代写")).isEqualTo(AiIntent.OUT_OF_SCOPE);
        assertThat(router.route("给我打个分，看看能得多少分")).isEqualTo(AiIntent.OUT_OF_SCOPE);
    }

    @Test
    void refuses_recommend_for_award_and_generation_requests() {
        assertThat(router.route("推荐一个容易获奖的赛道")).isEqualTo(AiIntent.OUT_OF_SCOPE);
        assertThat(router.route("帮我生成答辩PPT")).isEqualTo(AiIntent.OUT_OF_SCOPE);
        assertThat(router.route("帮我制作一段演示视频")).isEqualTo(AiIntent.OUT_OF_SCOPE);
    }

    @Test
    void keeps_certificate_and_rule_questions_in_scope() {
        assertThat(router.route("获奖证书由谁发放")).isNotEqualTo(AiIntent.OUT_OF_SCOPE);
        assertThat(router.route("答辩PPT是必须提交的材料吗")).isNotEqualTo(AiIntent.OUT_OF_SCOPE);
    }
}

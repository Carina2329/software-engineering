package com.campus.contest.module.ai.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IntentRouterTest {

    private final IntentRouter router = new IntentRouter();

    @Test
    void routes_eligibility_questions() {
        assertThat(router.route("我们队现在能不能报名？")).isEqualTo(AiIntent.ELIGIBILITY);
        assertThat(router.route("帮我看看报名资格")).isEqualTo(AiIntent.ELIGIBILITY);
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
    }
}

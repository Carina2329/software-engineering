package com.campus.contest.ai.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DomainNounRuleTest {

    private static final String MATERIALS = "[{material_name=项目报告}, {material_name=演示视频链接}, {material_name=源代码归档}]";

    @Test
    void flags_deliverable_absent_from_facts() {
        assertThat(DomainNounRule.unsupported("每队必须提交论文。", MATERIALS))
                .containsExactly("论文");
    }

    @Test
    void passes_when_facts_contain_the_deliverable() {
        assertThat(DomainNounRule.unsupported("需要提交项目报告和演示视频链接。", MATERIALS)).isEmpty();
    }

    @Test
    void ignores_generic_wording_without_deliverable_noun() {
        assertThat(DomainNounRule.unsupported("按页面提示上传材料即可。", MATERIALS)).isEmpty();
        assertThat(DomainNounRule.unsupported("", MATERIALS)).isEmpty();
        assertThat(DomainNounRule.unsupported(null, MATERIALS)).isEmpty();
    }

    @Test
    void flags_every_missing_noun_once() {
        assertThat(DomainNounRule.unsupported("还要交专利和获奖证书。", MATERIALS))
                .containsExactly("专利", "获奖证书");
    }
}

package com.campus.contest.module.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PromptRegistryTest {

    private final PromptRegistry promptRegistry = new PromptRegistry(new ObjectMapper());

    @Test
    void systemPromptRequiresNaturalUserFacingChinese() {
        String prompt = promptRegistry.systemPrompt(false);

        assertThat(prompt)
                .contains("使用完整、自然的中文")
                .contains("禁止出现英文文件名")
                .contains("下划线字段名")
                .contains("不要主动展示文档版本、页码、切片编号、token 数或接口耗时");
    }
}

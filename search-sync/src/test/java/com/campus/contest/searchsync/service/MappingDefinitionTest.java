package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MappingDefinitionTest {

    @Test
    void mappingMatchesFrozenContract() throws Exception {
        JsonNode mapping = JsonSupport.mapper().readTree(MappingDefinition.load());
        JsonNode properties = mapping.path("mappings").path("properties");

        assertThat(mapping.path("mappings").path("dynamic").asText()).isEqualTo("strict");
        assertThat(mapping.path("settings").path("analysis").path("analyzer")
                .path("contest_ik_max_word").path("tokenizer").asText())
                .isEqualTo("ik_max_word");
        assertThat(properties.size()).isEqualTo(20);
        assertThat(properties.path("edition_id").path("type").asText()).isEqualTo("keyword");
        assertThat(properties.path("contest_name").path("analyzer").asText())
                .isEqualTo("contest_ik_max_word");
        assertThat(properties.path("suggest").path("type").asText()).isEqualTo("completion");
        assertThat(properties.path("suggest").path("max_input_length").asInt())
                .isEqualTo(128);
    }
}

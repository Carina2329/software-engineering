package com.campus.contest.module.contest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ContestTrackOpenApiVersionTest {

    @Test
    void openApiAndInterfaceSummaryUseSameVersion() throws Exception {
        Path repositoryRoot = Path.of("..").toAbsolutePath().normalize();
        Path openApiPath = repositoryRoot.resolve("docs/api/openapi-v1.json");
        Path summaryPath = repositoryRoot.resolve("docs/api/接口汇总.md");

        JsonNode openApi = new ObjectMapper().readTree(Files.readString(openApiPath));
        String summary = Files.readString(summaryPath, StandardCharsets.UTF_8);

        assertThat(openApi.path("info").path("version").asText()).isEqualTo("1.7.1");
        assertThat(summary).contains("- 文档版本：1.7.1");
    }
}

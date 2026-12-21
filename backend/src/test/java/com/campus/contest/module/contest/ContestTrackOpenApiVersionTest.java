package com.campus.contest.module.contest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 防止 OpenAPI 文档版本、接口汇总版本和接口数量彼此不一致，属于公共契约漂移检查。 */
class ContestTrackOpenApiVersionTest {

    @Test
    /** 比较 openapi-v1.json 的 info.version 与接口汇总标题，并重算 HTTP 操作数量。 */
    void openApiAndInterfaceSummaryUseSameVersion() throws Exception {
        Path repositoryRoot = Path.of("..").toAbsolutePath().normalize();
        Path openApiPath = repositoryRoot.resolve("docs/api/openapi-v1.json");
        Path summaryPath = repositoryRoot.resolve("docs/api/接口汇总.md");

        JsonNode openApi = new ObjectMapper().readTree(Files.readString(openApiPath));
        String summary = Files.readString(summaryPath, StandardCharsets.UTF_8);

        String openApiVersion = openApi.path("info").path("version").asText();
        Matcher versionMatcher = Pattern.compile("- 文档版本：([^\\s]+)").matcher(summary);
        assertThat(versionMatcher.find()).isTrue();
        assertThat(versionMatcher.group(1)).isEqualTo(openApiVersion);
        int operationCount = 0;
        for (JsonNode path : openApi.path("paths")) {
            for (String method : new String[]{"get", "post", "patch", "put", "delete"}) {
                if (path.has(method)) {
                    operationCount++;
                }
            }
        }
        Matcher countMatcher = Pattern.compile("- 接口数量：(\\d+)").matcher(summary);
        assertThat(countMatcher.find()).isTrue();
        assertThat(Integer.parseInt(countMatcher.group(1))).isEqualTo(operationCount);
    }
}

package com.campus.contest.module.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewResultExportContractTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final List<String> REMOVED_IDS = List.of(
            "EP-060", "EP-061", "EP-062", "EP-063",
            "EP-064", "EP-065", "EP-066"
    );
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            ".java", ".ts", ".vue", ".sql", ".json", ".md", ".xml", ".yml", ".yaml"
    );

    @Test
    @DisplayName("当前 OpenAPI 与接口汇总仅各注册一次 EP-120/121，且不再含已删除占位接口")
    void currentContractsRegisterExportEndpointsAndDropPlaceholders() throws Exception {
        JsonNode openApi = new ObjectMapper().readTree(Files.readString(
                ROOT.resolve("docs/api/openapi-v1.json"), StandardCharsets.UTF_8));
        List<String> endpointIds = new ArrayList<>();
        for (JsonNode pathItem : openApi.path("paths")) {
            for (String method : List.of("get", "post", "put", "patch", "delete")) {
                if (pathItem.has(method)) {
                    endpointIds.add(pathItem.path(method).path("x-endpoint-id").asText());
                }
            }
        }
        assertThat(endpointIds).containsOnlyOnce("EP-120", "EP-121");
        assertThat(endpointIds).doesNotContainAnyElementsOf(REMOVED_IDS);
        assertThat(openApi.path("x-endpoint-count").asInt()).isEqualTo(endpointIds.size());
        assertThat(openApi.path("tags").findValuesAsText("name"))
                .doesNotContain("成绩公示");

        String summary = Files.readString(
                ROOT.resolve("docs/api/接口汇总.md"), StandardCharsets.UTF_8);
        List<String> summaryIds = new ArrayList<>();
        Matcher matcher = Pattern.compile("^\\| (EP-\\d+) \\|", Pattern.MULTILINE)
                .matcher(summary);
        while (matcher.find()) {
            summaryIds.add(matcher.group(1));
        }
        assertThat(summaryIds).hasSameSizeAs(endpointIds);
        assertThat(summaryIds).containsOnlyOnce("EP-120", "EP-121");
        assertThat(summaryIds).doesNotContainAnyElementsOf(REMOVED_IDS);
    }

    @Test
    @DisplayName("当前代码、接口文档和 SQL 不再引用 publication/appeal 占位权限")
    void currentSourcesDoNotReferenceRemovedPlaceholderPermissions() throws Exception {
        List<Path> files = new ArrayList<>();
        files.add(ROOT.resolve("docs/api/openapi-v1.json"));
        files.add(ROOT.resolve("docs/api/接口汇总.md"));
        for (String directory : List.of(
                "backend/src/main", "frontend/src", "docs/sql")) {
            try (Stream<Path> walked = Files.walk(ROOT.resolve(directory))) {
                walked.filter(Files::isRegularFile)
                        .filter(ReviewResultExportContractTest::isTextSource)
                        .forEach(files::add);
            }
        }
        for (Path file : files) {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            assertThat(content)
                    .as(file.toString())
                    .doesNotContain("publication:", "appeal:");
        }
    }

    @Test
    @DisplayName("历史归档仍保留 EP-060～EP-066")
    void archivesRetainRemovedPlaceholderIds() throws Exception {
        List<String> archivedContent = new ArrayList<>();
        try (Stream<Path> files = Files.walk(ROOT.resolve("docs/api/archive"))) {
            files.filter(Files::isRegularFile).forEach(path -> {
                try {
                    archivedContent.add(Files.readString(path, StandardCharsets.UTF_8));
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
        }
        String allArchives = String.join("\n", archivedContent);
        for (String id : REMOVED_IDS) {
            assertThat(allArchives).contains("\"x-endpoint-id\": \"" + id + "\"");
        }
    }

    @Test
    @DisplayName("pom.xml 只以固定版本引入 poi-ooxml 5.4.1")
    void pomUsesFixedPoiOoxmlVersion() throws Exception {
        String pom = Files.readString(ROOT.resolve("backend/pom.xml"), StandardCharsets.UTF_8);
        Pattern dependency = Pattern.compile("""
                <dependency>\\s*
                <groupId>org\\.apache\\.poi</groupId>\\s*
                <artifactId>poi-ooxml</artifactId>\\s*
                <version>5\\.4\\.1</version>\\s*
                </dependency>
                """, Pattern.COMMENTS);
        assertThat(dependency.matcher(pom).find()).isTrue();
        assertThat(pom.split("<artifactId>poi-ooxml</artifactId>", -1).length - 1)
                .isEqualTo(1);
    }

    private static boolean isTextSource(Path path) {
        String name = path.getFileName().toString();
        return TEXT_EXTENSIONS.stream().anyMatch(name::endsWith);
    }
}

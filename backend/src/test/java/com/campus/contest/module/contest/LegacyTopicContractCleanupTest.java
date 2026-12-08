package com.campus.contest.module.contest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyTopicContractCleanupTest {

    private static final Path REPOSITORY_ROOT = Path.of("..").toAbsolutePath().normalize();

    @Test
    void legacySelectionEndpointsAndFieldsAreAbsentFromCurrentContracts() throws Exception {
        JsonNode openApi = new ObjectMapper().readTree(Files.readString(
                REPOSITORY_ROOT.resolve("docs/api/openapi-v1.json")
        ));

        assertThat(openApi.path("paths").has("/teams/{team_id}/topic-selection")).isFalse();
        assertThat(openApi.path("paths").has("/teams/{team_id}/topic-selection/review")).isFalse();
        assertThat(openApi.path("paths").has("/editions/{edition_id}/topics")).isFalse();
        assertThat(openApi.toString()).doesNotContain(
                "topic_review_required",
                "topic_allocation_mode",
                "topic_change_limit",
                "\"topic_id\":{\"type\":\"string\",\"description\":\"赛题 ID\""
        );
    }

    @Test
    void currentBackendAndFrontendDoNotReferenceLegacyTeamTopicModel() throws Exception {
        List<Path> sourceRoots = List.of(
                REPOSITORY_ROOT.resolve("backend/src/main/java"),
                REPOSITORY_ROOT.resolve("frontend/src")
        );
        for (Path root : sourceRoots) {
            try (Stream<Path> files = Files.walk(root)) {
                List<String> offenders = files
                        .filter(Files::isRegularFile)
                        .filter(path -> {
                            String name = path.getFileName().toString();
                            return name.endsWith(".java") || name.endsWith(".ts")
                                    || name.endsWith(".vue");
                        })
                        .filter(path -> containsLegacyReference(path))
                        .map(Path::toString)
                        .toList();
                assertThat(offenders).isEmpty();
            }
        }
    }

    private boolean containsLegacyReference(Path path) {
        try {
            String source = Files.readString(path, StandardCharsets.UTF_8);
            return source.contains("team_topic_application")
                    || source.contains("topic-selection")
                    || source.contains("team.getTopicId")
                    || source.contains("team.setTopicId")
                    || source.contains("topicChangeLimit");
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot read " + path, exception);
        }
    }
}

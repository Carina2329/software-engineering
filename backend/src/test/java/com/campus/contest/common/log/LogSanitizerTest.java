package com.campus.contest.common.log;

import com.campus.contest.common.Result;
import com.campus.contest.module.work.dto.UploadDtos;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LogSanitizerTest {

    private ObjectMapper objectMapper;
    private LogSanitizer sanitizer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        sanitizer = new LogSanitizer(objectMapper);
    }

    @Test
    void sanitizesSensitiveArgumentsSkipsBinaryAndExtractsSafeResponseIds() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fileName", "project.pdf");
        payload.put("password", "secret-password");
        payload.put("otp", "123456");
        payload.put("nested", Map.of(
                "access_token", "secret-access-token",
                "name", "visible"
        ));
        UploadDtos.InitResponse response = new UploadDtos.InitResponse();
        response.setUploadId("77");
        response.setFileId("88");

        String json = sanitizer.sanitizePayload(
                new String[]{"request", "body"},
                new Object[]{payload, new byte[]{1, 2, 3}},
                true,
                Result.ok(response)
        );

        assertThat(json)
                .contains(
                        "\"fileName\":\"project.pdf\"",
                        "\"password\":\"[REDACTED]\"",
                        "\"otp\":\"[REDACTED]\"",
                        "\"access_token\":\"[REDACTED]\"",
                        "\"name\":\"visible\"",
                        "\"response_ids\":{\"upload_id\":\"77\",\"file_id\":\"88\"}"
                )
                .doesNotContain("secret-password", "123456", "secret-access-token", "\"body\"");
    }

    @Test
    void extractsOnlyWhitelistedResponseIdsEvenWhenParamsAreDisabled() {
        String json = sanitizer.sanitizePayload(
                null,
                new Object[]{"ignored"},
                false,
                Result.ok(Map.of(
                        "upload_id", "1",
                        "assignment_id", "2",
                        "secret", "hidden",
                        "id", 3
                ))
        );

        assertThat(json)
                .isEqualTo("{\"response_ids\":{\"upload_id\":\"1\",\"id\":\"3\"}}")
                .doesNotContain("assignment_id", "secret", "\"arguments\"");
    }

    @Test
    void redactsExistingJsonAndRejectsInvalidJson() {
        String sanitized = sanitizer.sanitizeJson(
                "{\"password\":\"p\",\"nested\":{\"refresh_token\":\"r\",\"name\":\"n\"}}"
        );

        assertThat(sanitized)
                .contains("\"password\":\"[REDACTED]\"", "\"refresh_token\":\"[REDACTED]\"", "\"name\":\"n\"")
                .doesNotContain("\"p\"", "\"r\"");
        assertThat(sanitizer.sanitizeJson("not-json"))
                .isEqualTo(LogSanitizer.UNSERIALIZABLE);
    }

    @Test
    void summarizesLongPayloadsAsValidJsonWithinLimit() throws Exception {
        String json = sanitizer.sanitizePayload(
                new String[]{"request"},
                new Object[]{Map.of("text", "x".repeat(3_000))},
                true,
                null
        );

        assertThat(json.length()).isLessThanOrEqualTo(LogSanitizer.MAX_PAYLOAD_LENGTH);
        assertThat(objectMapper.readTree(json).path("truncated").asBoolean()).isTrue();
        assertThat(objectMapper.readTree(json).path("preview").asText()).contains("xxxxx");
    }

    @Test
    void summarizesLongExistingJsonInsteadOfCuttingRawString() throws Exception {
        String json = sanitizer.sanitizeJson(
                "{\"password\":\"secret\",\"text\":\"" + "x".repeat(3_000) + "\"}"
        );

        assertThat(json.length()).isLessThanOrEqualTo(LogSanitizer.MAX_PAYLOAD_LENGTH);
        assertThat(objectMapper.readTree(json).path("truncated").asBoolean()).isTrue();
        assertThat(json)
                .contains("[REDACTED]")
                .doesNotContain("secret");

        String sanitizedAgain = sanitizer.sanitizeJson(json);
        assertThat(sanitizedAgain.length()).isLessThanOrEqualTo(LogSanitizer.MAX_PAYLOAD_LENGTH);
        assertThat(objectMapper.readTree(sanitizedAgain).path("truncated").asBoolean()).isTrue();
        assertThat(sanitizedAgain).isNotEqualTo(LogSanitizer.UNSERIALIZABLE);
    }
}

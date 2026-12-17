package com.campus.contest.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "RUN_SEAWEED_TESTS", matches = "true")
class SeaweedStorageIntegrationTest {

    @Test
    void finalCloseUploadUsesProgressAwareStreamingAndPreservesContent() throws Exception {
        Path tempDir = Files.createTempDirectory("seaweed-progress-test-");
        SeaweedStorage storage = new SeaweedStorage();
        ReflectionTestUtils.setField(
                storage,
                "endpoint",
                System.getenv().getOrDefault("SEAWEED_TEST_ENDPOINT", "http://127.0.0.1:8333")
        );
        ReflectionTestUtils.setField(storage, "bucket", "contest-files");
        ReflectionTestUtils.setField(storage, "region", "us-east-1");
        ReflectionTestUtils.setField(storage, "accessKey", "");
        ReflectionTestUtils.setField(storage, "secretKey", "");
        ReflectionTestUtils.setField(storage, "tempDir", tempDir.toString());
        String path = "tests/upload-progress-" + UUID.randomUUID();
        byte[] content = "real-seaweed-upload-progress".getBytes(StandardCharsets.UTF_8);
        AtomicInteger callbacks = new AtomicInteger();

        storage.init();
        try {
            try (OutputStream output = storage.create(path, callbacks::incrementAndGet)) {
                output.write(content);
            }

            assertThat(callbacks.get()).isPositive();
            try (var input = storage.open(path)) {
                assertThat(input.readAllBytes()).isEqualTo(content);
            }
        } finally {
            storage.delete(path);
            storage.close();
            try (var paths = Files.walk(tempDir)) {
                for (Path item : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(item);
                }
            }
        }
    }
}

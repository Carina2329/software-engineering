package com.campus.contest.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 StorageService 在 local 与 SeaweedFS 两种配置下的条件装配和读写删除能力。
 *
 * <p>SeaweedFS 测试默认使用隔离桶 contest-files-foundation-test，临时目录固定在
 * target/foundation-storage-evidence/seaweed-temp，不继承共享 bucket 或共享临时目录。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_FOUNDATION_STORAGE_TESTS", matches = "true")
class FoundationStorageSwitchTest {

    private static final Path STORAGE_ROOT =
            Path.of("target", "foundation-storage-evidence");

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(StorageImplementations.class);

    @AfterEach
    void cleanRelativeStorageRoot() throws IOException {
        if (!Files.exists(STORAGE_ROOT)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(STORAGE_ROOT)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    throw new IllegalStateException("Failed to clean test storage path " + path, exception);
                }
            });
        }
    }

    @Test
    void localStorageIsSelectedAndRoundTripsWithRelativeRoot() {
        contextRunner
                .withPropertyValues(
                        "storage.type=local",
                        "storage.root=" + STORAGE_ROOT.resolve("local").toString().replace('\\', '/')
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(StorageService.class);
                    StorageService storage = context.getBean(StorageService.class);

                    assertThat(storage).isInstanceOf(LocalStorage.class);
                    assertThat(storage.type()).isEqualTo(1);
                    roundTrip(storage, "local-storage-ok");
                });
    }

    @Test
    void seaweedStorageIsSelectedAndRoundTripsWithAnonymousLocalCredentials() {
        String endpoint = environment("FOUNDATION_SEAWEEDFS_ENDPOINT", "http://127.0.0.1:8333");
        String bucket = environment(
                "FOUNDATION_SEAWEEDFS_BUCKET",
                "contest-files-foundation-test"
        );
        String region = environment("FOUNDATION_SEAWEEDFS_REGION", "us-east-1");
        String accessKey = environment("FOUNDATION_SEAWEEDFS_ACCESS_KEY", "");
        String secretKey = environment("FOUNDATION_SEAWEEDFS_SECRET_KEY", "");
        String tempDir = STORAGE_ROOT.resolve("seaweed-temp").toString().replace('\\', '/');

        contextRunner
                .withPropertyValues(
                        "storage.type=seaweedfs",
                        "storage.root=" + STORAGE_ROOT.resolve("local").toString().replace('\\', '/'),
                        "storage.seaweedfs.endpoint=" + endpoint,
                        "storage.seaweedfs.bucket=" + bucket,
                        "storage.seaweedfs.region=" + region,
                        "storage.seaweedfs.access-key=" + accessKey,
                        "storage.seaweedfs.secret-key=" + secretKey,
                        "storage.seaweedfs.temp-dir=" + tempDir
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(StorageService.class);
                    StorageService storage = context.getBean(StorageService.class);

                    assertThat(storage).isInstanceOf(SeaweedStorage.class);
                    assertThat(storage.type()).isEqualTo(2);
                    roundTrip(storage, "seaweedfs-storage-ok");
                });
    }

    private void roundTrip(StorageService storage, String payload) throws IOException {
        byte[] expected = payload.getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "foundation-storage-evidence.txt",
                "text/plain",
                expected
        );
        String relativePath = storage.store(file);
        try {
            Resource resource = storage.load(relativePath);
            assertThat(resource).isNotNull();
            assertThat(resource.getContentAsByteArray()).containsExactly(expected);
        } finally {
            storage.delete(relativePath);
        }
        assertThat(storage.load(relativePath)).isNull();
    }

    private String environment(String key, String fallback) {
        String value = System.getenv(key);
        return value == null ? fallback : value;
    }

    @Configuration(proxyBeanMethods = false)
    @Import({LocalStorage.class, SeaweedStorage.class})
    static class StorageImplementations {
    }
}

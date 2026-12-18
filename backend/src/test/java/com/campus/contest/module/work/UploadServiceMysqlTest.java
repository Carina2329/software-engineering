package com.campus.contest.module.work;

import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.config.MybatisPlusConfig;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.module.work.dto.FileUploadResult;
import com.campus.contest.module.work.dto.UploadDtos;
import com.campus.contest.module.work.mapper.FileChunkMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.service.impl.FileServiceImpl;
import com.campus.contest.module.work.service.impl.UploadServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.LocalStorage;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.core.io.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@EnabledIfEnvironmentVariable(named = "RUN_UPLOAD_MYSQL_TESTS", matches = "true")
@SpringBootTest(
        classes = UploadServiceMysqlTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${UPLOAD_TEST_DB_URL:jdbc:mysql://localhost:3306/contest_upload_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${UPLOAD_TEST_DB_USERNAME:root}",
                "spring.datasource.password=${UPLOAD_TEST_DB_PASSWORD:}",
                "mybatis-plus.configuration.map-underscore-to-camel-case=true",
                "mybatis-plus.configuration.local-cache-scope=STATEMENT"
        }
)
class UploadServiceMysqlTest {

    private static final long USER_A = 91_001L;
    private static final long USER_B = 91_002L;
    private static final int CHUNK_SIZE = 1024;

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UploadTaskMapper uploadTaskMapper;
    @Autowired
    private FileChunkMapper fileChunkMapper;
    @Autowired
    private FileMapper fileMapper;
    @Autowired
    private WorkFileMapper workFileMapper;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private Path storageRoot;
    private LocalStorage storage;
    private ThreadLocalCurrentUser currentUser;
    private UploadServiceImpl service;
    private FileServiceImpl fileService;

    @BeforeEach
    void setUp() throws IOException {
        cleanupTestRows();
        storageRoot = Files.createTempDirectory("upload-service-mysql-");
        storage = new LocalStorage();
        ReflectionTestUtils.setField(storage, "root", storageRoot.toString());
        currentUser = new ThreadLocalCurrentUser();
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T04:00:00Z"), TimeConfig.BUSINESS_ZONE);
        service = new UploadServiceImpl(
                uploadTaskMapper,
                fileChunkMapper,
                fileMapper,
                storage,
                currentUser,
                TestInfrastructure.passthroughIdempotencyService(),
                transactionTemplate,
                clock
        );
        fileService = new FileServiceImpl(
                storage,
                currentUser,
                workFileMapper,
                transactionTemplate,
                clock
        );
        ReflectionTestUtils.setField(fileService, "baseMapper", fileMapper);
    }

    @AfterEach
    void tearDown() throws IOException {
        cleanupTestRows();
        if (storageRoot != null && Files.exists(storageRoot)) {
            try (var paths = Files.walk(storageRoot)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @Test
    void outOfOrderMergeAndSoftDeletedContentRestorationWorkInRealMysql() throws Exception {
        currentUser.set(USER_A);
        byte[] content = content(2 * CHUNK_SIZE);
        String sha256 = sha256(content);
        String fileName = "upload-it-" + UUID.randomUUID() + ".txt";

        UploadDtos.InitResponse firstInit = init(fileName, content, sha256);
        uploadChunk(firstInit, content, 1);
        uploadChunk(firstInit, content, 0);
        UploadDtos.MergeResponse firstMerge = merge(firstInit, "merge-one");

        long firstFileId = Long.parseLong(firstMerge.getFileId());
        String firstPath = jdbcTemplate.queryForObject(
                "SELECT storage_path FROM file WHERE id = ?",
                String.class,
                firstFileId
        );
        assertThat(firstPath)
                .matches("files/" + firstInit.getUploadId() + "/3/[0-9a-f-]{36}");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT mime_type FROM file WHERE id = ?",
                String.class,
                firstFileId
        )).isEqualTo("text/plain");
        assertThat(storage.open(firstPath).readAllBytes()).isEqualTo(content);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM file_chunk WHERE upload_id = ?",
                Integer.class,
                Long.parseLong(firstInit.getUploadId())
        )).isZero();

        jdbcTemplate.update(
                """
                UPDATE file
                SET deleted = 1, deleted_at = NOW(), version = version + 1
                WHERE id = ?
                """,
                firstFileId
        );
        storage.delete(firstPath);

        UploadDtos.InitResponse restoredInit = init(fileName, content, sha256);
        assertThat(restoredInit.isInstant()).isFalse();
        assertThat(restoredInit.getUploadId()).isNotEqualTo(firstInit.getUploadId());
        uploadChunk(restoredInit, content, 0);
        uploadChunk(restoredInit, content, 1);
        UploadDtos.MergeResponse restoredMerge = merge(restoredInit, "merge-restored");

        assertThat(restoredMerge.getFileId()).isEqualTo(String.valueOf(firstFileId));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT deleted FROM file WHERE id = ?",
                Integer.class,
                firstFileId
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM file WHERE id = ?",
                Object.class,
                firstFileId
        )).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT version FROM file WHERE id = ?",
                Integer.class,
                firstFileId
        )).isEqualTo(2);
        String restoredPath = jdbcTemplate.queryForObject(
                "SELECT storage_path FROM file WHERE id = ?",
                String.class,
                firstFileId
        );
        assertThat(restoredPath).isNotEqualTo(firstPath);
        assertThat(storage.open(restoredPath).readAllBytes()).isEqualTo(content);
    }

    @Test
    void concurrentUsersMergingSameContentNeverExpose500() throws Exception {
        byte[] content = content(CHUNK_SIZE);
        String sha256 = sha256(content);
        String fileName = "upload-it-" + UUID.randomUUID() + ".txt";

        currentUser.set(USER_A);
        UploadDtos.InitResponse first = init(fileName, content, sha256);
        uploadChunk(first, content, 0);
        currentUser.set(USER_B);
        UploadDtos.InitResponse second = init(fileName, content, sha256);
        uploadChunk(second, content, 0);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<MergeOutcome> firstOutcome = executor.submit(() ->
                    concurrentMerge(first, USER_A, "merge-a", ready, start));
            Future<MergeOutcome> secondOutcome = executor.submit(() ->
                    concurrentMerge(second, USER_B, "merge-b", ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<MergeOutcome> outcomes = List.of(
                    firstOutcome.get(20, TimeUnit.SECONDS),
                    secondOutcome.get(20, TimeUnit.SECONDS)
            );
            assertThat(outcomes.stream().filter(MergeOutcome::success).count()).isEqualTo(1);
            assertThat(outcomes.stream().filter(outcome -> !outcome.success()).count()).isEqualTo(1);
            assertThat(outcomes.stream()
                    .filter(outcome -> !outcome.success())
                    .findFirst()
                    .orElseThrow()
                    .code()).isEqualTo(409);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM file WHERE sha256 = ? AND storage_type = 1",
                    Integer.class,
                    sha256
            )).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            currentUser.remove();
        }
    }

    @Test
    void mergeWaitsForChunkRowLockAndCannotOverwriteCommittedChunk() throws Exception {
        currentUser.set(USER_A);
        byte[] original = content(CHUNK_SIZE);
        String fileName = "upload-it-" + UUID.randomUUID() + ".txt";
        UploadDtos.InitResponse init = init(fileName, original, sha256(original));
        uploadChunk(init, original, 0);

        byte[] replacement = new byte[CHUNK_SIZE];
        Arrays.fill(replacement, (byte) 0x5A);
        CountDownLatch writeEntered = new CountDownLatch(1);
        CountDownLatch allowWriteCommit = new CountDownLatch(1);
        StorageService blockingStorage = new BlockingWriteStorage(
                storage,
                writeEntered,
                allowWriteCommit
        );
        UploadServiceImpl blockingUploadService = new UploadServiceImpl(
                uploadTaskMapper,
                fileChunkMapper,
                fileMapper,
                blockingStorage,
                currentUser,
                TestInfrastructure.passthroughIdempotencyService(),
                new TransactionTemplate(transactionManager),
                Clock.fixed(Instant.parse("2026-12-17T04:00:00Z"), TimeConfig.BUSINESS_ZONE)
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> chunkFuture = executor.submit(() -> {
                currentUser.set(USER_A);
                try {
                    blockingUploadService.uploadChunk(
                            Long.parseLong(init.getUploadId()),
                            0,
                            sha256(replacement),
                            replacement
                    );
                } finally {
                    currentUser.remove();
                }
            });
            assertThat(writeEntered.await(10, TimeUnit.SECONDS)).isTrue();

            CountDownLatch mergeStarted = new CountDownLatch(1);
            Future<MergeOutcome> mergeFuture = executor.submit(() -> {
                currentUser.set(USER_A);
                mergeStarted.countDown();
                try {
                    UploadDtos.MergeResponse response = merge(init, "merge-during-chunk");
                    return new MergeOutcome(true, response.getFileId(), 0);
                } catch (BizException exception) {
                    return new MergeOutcome(false, null, exception.getCode());
                } finally {
                    currentUser.remove();
                }
            });
            assertThat(mergeStarted.await(10, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(300);
            assertThat(mergeFuture.isDone())
                    .as("merge 必须等待分片事务释放 upload_task 行锁")
                    .isFalse();

            allowWriteCommit.countDown();
            chunkFuture.get(20, TimeUnit.SECONDS);
            MergeOutcome outcome = mergeFuture.get(20, TimeUnit.SECONDS);

            assertThat(outcome.success()).isFalse();
            assertThat(outcome.code()).isEqualTo(409);
            Long uploadId = Long.parseLong(init.getUploadId());
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM upload_task WHERE id = ?",
                    Integer.class,
                    uploadId
            )).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM file_chunk WHERE upload_id = ?",
                    Integer.class,
                    uploadId
            )).isEqualTo(1);
            String chunkPath = jdbcTemplate.queryForObject(
                    "SELECT chunk_path FROM file_chunk WHERE upload_id = ? AND chunk_index = 0",
                    String.class,
                    uploadId
            );
            assertThat(storage.open(chunkPath).readAllBytes()).isEqualTo(replacement);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM file WHERE original_name = ?",
                    Integer.class,
                    fileName
            )).isZero();
        } finally {
            allowWriteCommit.countDown();
            executor.shutdownNow();
            currentUser.remove();
        }
    }

    @Test
    void abortCannotInterruptMergingOrDeleteCompletedTask() throws Exception {
        currentUser.set(USER_A);
        byte[] content = content(CHUNK_SIZE);
        String fileName = "upload-it-" + UUID.randomUUID() + ".txt";
        UploadDtos.InitResponse init = init(fileName, content, sha256(content));
        uploadChunk(init, content, 0);

        CountDownLatch mergeCreating = new CountDownLatch(1);
        CountDownLatch allowMergeCreate = new CountDownLatch(1);
        StorageService blockingStorage = new BlockingCreateStorage(
                storage,
                mergeCreating,
                allowMergeCreate
        );
        UploadServiceImpl mergeService = new UploadServiceImpl(
                uploadTaskMapper,
                fileChunkMapper,
                fileMapper,
                blockingStorage,
                currentUser,
                TestInfrastructure.passthroughIdempotencyService(),
                new TransactionTemplate(transactionManager),
                Clock.fixed(Instant.parse("2026-12-17T04:00:00Z"), TimeConfig.BUSINESS_ZONE)
        );

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<UploadDtos.MergeResponse> mergeFuture = executor.submit(() -> {
                currentUser.set(USER_A);
                try {
                    return mergeService.merge(
                            Long.parseLong(init.getUploadId()),
                            new UploadDtos.MergeRequest(),
                            "merge-abort-race"
                    );
                } finally {
                    currentUser.remove();
                }
            });
            assertThat(mergeCreating.await(10, TimeUnit.SECONDS)).isTrue();

            Long uploadId = Long.parseLong(init.getUploadId());
            BizException abortFailure = catchThrowableOfType(
                    () -> service.abort(uploadId),
                    BizException.class
            );
            assertThat(abortFailure).isNotNull();
            assertThat(abortFailure.getCode()).isEqualTo(409);
            assertThat(abortFailure.getData())
                    .isEqualTo(Map.of("reason", "upload-merge-in-progress"));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM upload_task WHERE id = ?",
                    Integer.class,
                    uploadId
            )).isEqualTo(2);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT deleted FROM upload_task WHERE id = ?",
                    Integer.class,
                    uploadId
            )).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM file_chunk WHERE upload_id = ?",
                    Integer.class,
                    uploadId
            )).isEqualTo(1);

            allowMergeCreate.countDown();
            UploadDtos.MergeResponse merged = mergeFuture.get(20, TimeUnit.SECONDS);
            assertThat(merged.getStatus()).isEqualTo("COMPLETED");

            BizException completedAbort = catchThrowableOfType(
                    () -> service.abort(uploadId),
                    BizException.class
            );
            assertThat(completedAbort).isNotNull();
            assertThat(completedAbort.getCode()).isEqualTo(409);
            assertThat(completedAbort.getData())
                    .isEqualTo(Map.of("reason", "upload-already-completed"));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM upload_task WHERE id = ?",
                    Integer.class,
                    uploadId
            )).isEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT deleted FROM upload_task WHERE id = ?",
                    Integer.class,
                    uploadId
            )).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM file WHERE original_name = ?",
                    Integer.class,
                    fileName
            )).isEqualTo(1);
        } finally {
            allowMergeCreate.countDown();
            executor.shutdownNow();
            currentUser.remove();
        }
    }

    @Test
    void batchUploadCommitsOtherNineteenFilesWhenOneContentConflicts() throws Exception {
        currentUser.set(USER_A);
        byte[] conflictContent = content(CHUNK_SIZE);
        String conflictSha = sha256(conflictContent);
        jdbcTemplate.update(
                """
                INSERT INTO file
                    (original_name, mime_type, file_size, storage_type, storage_path,
                     sha256, uploader_id, created_at, created_by, deleted, version)
                VALUES ('upload-batch-it-conflict.txt', 'text/plain', ?, 1,
                        'files/existing-conflict', ?, ?, NOW(), ?, 0, 0)
                """,
                conflictContent.length,
                conflictSha,
                USER_B,
                USER_B
        );

        List<MultipartFile> inputs = new java.util.ArrayList<>();
        inputs.add(new MockMultipartFile(
                "files",
                "upload-batch-it-00.txt",
                "text/plain",
                conflictContent
        ));
        for (int index = 1; index < 20; index++) {
            byte[] bytes = ("batch-file-" + index + "-" + UUID.randomUUID())
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            inputs.add(new MockMultipartFile(
                    "files",
                    "upload-batch-it-" + String.format("%02d", index) + ".txt",
                    "text/plain",
                    bytes
            ));
        }

        List<FileUploadResult> results = fileService.batchUpload(inputs, "WORK");

        assertThat(results).hasSize(20);
        assertThat(results.get(0).isSuccess()).isFalse();
        assertThat(results.get(0).getError()).contains("文件内容与现有记录冲突");
        assertThat(results.subList(1, 20))
                .allMatch(FileUploadResult::isSuccess);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM file WHERE original_name LIKE 'upload-batch-it-%'",
                Integer.class
        )).isEqualTo(20);
        try (var paths = Files.walk(storageRoot.resolve("files"))) {
            long physicalFiles = paths
                    .filter(Files::isRegularFile)
                    .count();
            assertThat(physicalFiles).isEqualTo(19);
        }
    }

    private UploadDtos.InitResponse init(String name, byte[] content, String sha256) {
        UploadDtos.InitRequest request = new UploadDtos.InitRequest();
        request.setFileName(name);
        request.setTotalSize((long) content.length);
        request.setChunkSize(CHUNK_SIZE);
        request.setSha256(sha256);
        return service.init(request, UUID.randomUUID().toString());
    }

    private void uploadChunk(
            UploadDtos.InitResponse init,
            byte[] content,
            int chunkIndex
    ) {
        int start = chunkIndex * CHUNK_SIZE;
        int end = Math.min(start + CHUNK_SIZE, content.length);
        byte[] chunk = Arrays.copyOfRange(content, start, end);
        service.uploadChunk(
                Long.parseLong(init.getUploadId()),
                chunkIndex,
                sha256(chunk),
                chunk
        );
    }

    private UploadDtos.MergeResponse merge(
            UploadDtos.InitResponse init,
            String idempotencyKey
    ) {
        return service.merge(
                Long.parseLong(init.getUploadId()),
                new UploadDtos.MergeRequest(),
                idempotencyKey
        );
    }

    private MergeOutcome concurrentMerge(
            UploadDtos.InitResponse init,
            long userId,
            String key,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        currentUser.set(userId);
        ready.countDown();
        start.await(10, TimeUnit.SECONDS);
        try {
            UploadDtos.MergeResponse response = merge(init, key);
            return new MergeOutcome(true, response.getFileId(), 0);
        } catch (BizException exception) {
            return new MergeOutcome(false, null, exception.getCode());
        } finally {
            currentUser.remove();
        }
    }

    private byte[] content(int size) {
        byte[] bytes = new byte[size];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) (index * 31);
        }
        return bytes;
    }

    private String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value)
            );
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void cleanupTestRows() {
        jdbcTemplate.update(
                """
                DELETE FROM file_chunk
                WHERE upload_id IN (
                    SELECT id FROM upload_task WHERE file_name LIKE 'upload-it-%'
                )
                """
        );
        jdbcTemplate.update("DELETE FROM upload_task WHERE file_name LIKE 'upload-it-%'");
        jdbcTemplate.update(
                "DELETE FROM file WHERE original_name LIKE 'upload-it-%' OR original_name LIKE 'upload-batch-it-%'"
        );
    }

    private record MergeOutcome(
            boolean success,
            String fileId,
            Integer code
    ) {
    }

    private static final class BlockingWriteStorage implements StorageService {
        private final StorageService delegate;
        private final CountDownLatch writeEntered;
        private final CountDownLatch allowWrite;

        private BlockingWriteStorage(
                StorageService delegate,
                CountDownLatch writeEntered,
                CountDownLatch allowWrite
        ) {
            this.delegate = delegate;
            this.writeEntered = writeEntered;
            this.allowWrite = allowWrite;
        }

        @Override
        public int type() {
            return delegate.type();
        }

        @Override
        public String store(MultipartFile file) {
            return delegate.store(file);
        }

        @Override
        public Resource load(String relativePath) {
            return delegate.load(relativePath);
        }

        @Override
        public void delete(String relativePath) {
            delegate.delete(relativePath);
        }

        @Override
        public void write(String relativePath, InputStream in) {
            writeEntered.countDown();
            try {
                if (!allowWrite.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("等待测试释放分片写入超时");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("分片写入被中断", exception);
            }
            delegate.write(relativePath, in);
        }

        @Override
        public InputStream open(String relativePath) {
            return delegate.open(relativePath);
        }

        @Override
        public OutputStream create(String relativePath) {
            return delegate.create(relativePath);
        }
    }

    private static final class BlockingCreateStorage implements StorageService {
        private final StorageService delegate;
        private final CountDownLatch createEntered;
        private final CountDownLatch allowCreate;
        private final AtomicBoolean blocked = new AtomicBoolean();

        private BlockingCreateStorage(
                StorageService delegate,
                CountDownLatch createEntered,
                CountDownLatch allowCreate
        ) {
            this.delegate = delegate;
            this.createEntered = createEntered;
            this.allowCreate = allowCreate;
        }

        @Override
        public int type() {
            return delegate.type();
        }

        @Override
        public String store(MultipartFile file) {
            return delegate.store(file);
        }

        @Override
        public Resource load(String relativePath) {
            return delegate.load(relativePath);
        }

        @Override
        public void delete(String relativePath) {
            delegate.delete(relativePath);
        }

        @Override
        public void write(String relativePath, InputStream in) {
            delegate.write(relativePath, in);
        }

        @Override
        public InputStream open(String relativePath) {
            return delegate.open(relativePath);
        }

        @Override
        public OutputStream create(String relativePath) {
            return delegate.create(relativePath);
        }

        @Override
        public OutputStream create(String relativePath, Runnable onProgress) {
            if (blocked.compareAndSet(false, true)) {
                createEntered.countDown();
                try {
                    if (!allowCreate.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("等待测试释放合并创建超时");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("合并创建被中断", exception);
                }
            }
            return delegate.create(relativePath, onProgress);
        }
    }

    private static final class ThreadLocalCurrentUser implements CurrentUserProvider {
        private final ThreadLocal<Long> userId = new ThreadLocal<>();

        void set(long value) {
            userId.set(value);
        }

        void remove() {
            userId.remove();
        }

        @Override
        public Long requireUserId() {
            Long value = userId.get();
            if (value == null || value <= 0) {
                throw new IllegalStateException("测试用户未设置");
            }
            return value;
        }

        @Override
        public String requireSessionId() {
            return "upload-test-session";
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.campus.contest.module.work.mapper")
    @Import(MybatisPlusConfig.class)
    static class TestApplication {
    }
}

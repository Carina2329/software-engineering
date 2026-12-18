package com.campus.contest.module.work;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.module.work.dto.UploadDtos;
import com.campus.contest.module.work.entity.FileChunkDO;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.entity.UploadTaskDO;
import com.campus.contest.module.work.mapper.FileChunkMapper;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.UploadTaskMapper;
import com.campus.contest.module.work.service.impl.UploadServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.apache.ibatis.builder.MapperBuilderAssistant;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UploadServiceImplReliabilityTest {

    private static final Long USER_ID = 2L;
    private static final Long UPLOAD_ID = 77L;
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-17T04:00:00Z"),
            TimeConfig.BUSINESS_ZONE
    );

    @Mock
    private UploadTaskMapper uploadTaskMapper;
    @Mock
    private FileChunkMapper fileChunkMapper;
    @Mock
    private FileMapper fileMapper;
    @Mock
    private StorageService storageService;
    @Mock
    private CurrentUserProvider currentUserProvider;

    private UploadServiceImpl service;

    @BeforeAll
    static void initializeTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, UploadTaskDO.class);
        TableInfoHelper.initTableInfo(assistant, FileChunkDO.class);
        TableInfoHelper.initTableInfo(assistant, FileDO.class);
    }

    @BeforeEach
    void setUp() {
        service = new UploadServiceImpl(
                uploadTaskMapper,
                fileChunkMapper,
                fileMapper,
                storageService,
                currentUserProvider,
                TestInfrastructure.passthroughIdempotencyService(),
                TestInfrastructure.transactionTemplate(),
                CLOCK
        );
        lenient().when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        lenient().when(storageService.type()).thenReturn(2);
    }

    @Test
    void largeUploadRequiresFileSha256() {
        UploadDtos.InitRequest request = new UploadDtos.InitRequest();
        request.setFileName("report.pdf");
        request.setTotalSize(1024L);
        request.setChunkSize(1024);

        assertThatThrownBy(() -> service.init(request, "init-key"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));

        verifyNoInteractions(uploadTaskMapper, fileMapper);
    }

    @Test
    void rejectsUnsafeOriginalFileNameBeforeCreatingTask() {
        UploadDtos.InitRequest request = new UploadDtos.InitRequest();
        request.setFileName("foo.pdf/../../other");
        request.setTotalSize(1024L);
        request.setChunkSize(1024);
        request.setSha256(sha256("file"));

        assertThatThrownBy(() -> service.init(request, "unsafe-name"))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));

        verifyNoInteractions(uploadTaskMapper, fileMapper);
    }

    @Test
    void sameUploaderExistingFileUsesInstantUpload() {
        UploadDtos.InitRequest request = initRequest("report.pdf", sha256("file"));
        FileDO existing = file(USER_ID, 0, "files/existing");
        when(fileMapper.selectList(any())).thenReturn(List.of(existing));

        UploadDtos.InitResponse response = service.init(request, "instant-key");

        assertThat(response.isInstant()).isTrue();
        assertThat(response.getFileId()).isEqualTo("9");
        verify(uploadTaskMapper, never()).insert(any(UploadTaskDO.class));
    }

    @Test
    void anotherUsersExistingContentReturnsControlledConflict() {
        UploadDtos.InitRequest request = initRequest("report.pdf", sha256("file"));
        when(fileMapper.selectList(any())).thenReturn(List.of(file(9L, 0, "files/existing")));

        assertThatThrownBy(() -> service.init(request, "other-user"))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(409);
                    assertThat(error.getMessage()).contains("文件内容与现有记录冲突");
                });
        verify(uploadTaskMapper, never()).insert(any(UploadTaskDO.class));
    }

    @Test
    void chunkUploadWritesUniquePathAndDeletesOldPathAfterCommit() throws Exception {
        UploadTaskDO task = uploadingTask(0);
        FileChunkDO existing = chunk(0, "chunks/77/0/old.part", "old");
        byte[] body = "new-content".getBytes(StandardCharsets.UTF_8);
        String hash = sha256(body);

        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID)).thenReturn(task);
        when(fileChunkMapper.selectOne(any())).thenReturn(existing);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(existing));
        when(uploadTaskMapper.update(any(), any())).thenReturn(1);

        service.uploadChunk(UPLOAD_ID, 0, hash, body);

        ArgumentCaptor<String> pathCaptor = ArgumentCaptor.forClass(String.class);
        verify(storageService).write(pathCaptor.capture(), any(InputStream.class));
        assertThat(pathCaptor.getValue())
                .matches("chunks/77/0/[0-9a-f-]{36}\\.part")
                .isNotEqualTo("chunks/77/0/old.part");
        assertThat(existing.getChunkPath()).isEqualTo(pathCaptor.getValue());
        assertThat(existing.getSha256()).isEqualTo(hash);
        verify(storageService).delete("chunks/77/0/old.part");
        verify(uploadTaskMapper).update(any(), any());
    }

    @Test
    void chunkDatabaseFailureDeletesOnlyNewPathAndPreservesOldChunk() {
        UploadTaskDO task = uploadingTask(0);
        FileChunkDO existing = chunk(0, "chunks/77/0/old.part", "old");
        byte[] body = "new-content".getBytes(StandardCharsets.UTF_8);
        String hash = sha256(body);

        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID)).thenReturn(task);
        when(fileChunkMapper.selectOne(any())).thenReturn(existing);
        when(uploadTaskMapper.update(any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.uploadChunk(UPLOAD_ID, 0, hash, body))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(409));

        ArgumentCaptor<String> deletedPath = ArgumentCaptor.forClass(String.class);
        verify(storageService).delete(deletedPath.capture());
        assertThat(deletedPath.getValue())
                .matches("chunks/77/0/[0-9a-f-]{36}\\.part")
                .isNotEqualTo("chunks/77/0/old.part");
        verify(storageService, never()).delete("chunks/77/0/old.part");
    }

    @Test
    void mergeSortsChunksByIndexAndCommitsUniqueFinalPathWithoutMove() throws Exception {
        byte[] part0 = "hello".getBytes(StandardCharsets.UTF_8);
        byte[] part1 = "world".getBytes(StandardCharsets.UTF_8);
        String expected = sha256("helloworld".getBytes(StandardCharsets.UTF_8));
        UploadTaskDO initial = uploadingTask(0);
        initial.setTotalSize(10L);
        initial.setExpectedSha256(expected);

        FileChunkDO first = chunk(0, "chunks/77/0/a.part", sha256(part0));
        FileChunkDO second = chunk(1, "chunks/77/1/b.part", sha256(part1));
        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenReturn(initial);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(second, first));

        AtomicInteger version = new AtomicInteger(0);
        AtomicInteger status = new AtomicInteger(1);
        AtomicInteger updateCalls = new AtomicInteger();
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID)).thenAnswer(invocation ->
                copyTask(initial, status.get(), version.get()));
        when(uploadTaskMapper.update(any(), any())).thenAnswer(invocation -> {
            int call = updateCalls.incrementAndGet();
            if (call == 1) {
                status.set(2);
                version.set(1);
            } else {
                status.set(3);
                version.set(2);
            }
            return 1;
        });
        when(fileMapper.selectList(any())).thenReturn(List.of());
        when(fileMapper.insert(any(FileDO.class))).thenAnswer(invocation -> {
            FileDO file = invocation.getArgument(0);
            file.setId(99L);
            return 1;
        });
        when(storageService.open("chunks/77/0/a.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream(part0));
        when(storageService.open("chunks/77/1/b.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream(part1));
        AtomicReference<ByteArrayOutputStream> output = new AtomicReference<>();
        AtomicReference<String> createdPath = new AtomicReference<>();
        when(storageService.create(anyString(), any(Runnable.class))).thenAnswer(invocation -> {
            createdPath.set(invocation.getArgument(0));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            output.set(bytes);
            return bytes;
        });

        UploadDtos.MergeResponse response = service.merge(
                UPLOAD_ID,
                new UploadDtos.MergeRequest(),
                "merge-key"
        );

        assertThat(response.getFileId()).isEqualTo("99");
        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        assertThat(output.get().toByteArray()).isEqualTo("helloworld".getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<FileDO> fileCaptor = ArgumentCaptor.forClass(FileDO.class);
        verify(fileMapper).insert(fileCaptor.capture());
        assertThat(fileCaptor.getValue().getStoragePath())
                .isEqualTo(createdPath.get())
                .matches("files/77/1/[0-9a-f-]{36}");
        assertThat(fileCaptor.getValue().getMimeType()).isEqualTo("text/plain");
        verify(storageService, never()).delete(createdPath.get());
        verify(storageService).delete("chunks/77/0/a.part");
        verify(storageService).delete("chunks/77/1/b.part");
    }

    @Test
    void mergeClaimReportsVersionChangeWhenChunkWonRaceBeforeClaim() {
        byte[] content = "helloworld".getBytes(StandardCharsets.UTF_8);
        UploadTaskDO initial = uploadingTask(0);
        initial.setTotalSize((long) content.length);
        initial.setExpectedSha256(sha256(content));
        FileChunkDO first = chunk(0, "chunks/77/0/a.part", sha256("hello"));
        FileChunkDO second = chunk(1, "chunks/77/1/b.part", sha256("world"));

        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenReturn(initial);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(first, second));
        when(storageService.open("chunks/77/0/a.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
        when(storageService.open("chunks/77/1/b.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("world".getBytes(StandardCharsets.UTF_8)));
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID))
                .thenAnswer(invocation -> copyTask(initial, 1, 7));

        assertThatThrownBy(() -> service.merge(
                UPLOAD_ID,
                new UploadDtos.MergeRequest(),
                "claim-version-race"
        )).isInstanceOfSatisfying(BizException.class, error -> {
            assertThat(error.getCode()).isEqualTo(409);
            assertThat(error.getData()).isEqualTo(Map.of("reason", "upload-state-changed"));
        });

        verify(uploadTaskMapper, never()).update(any(), any());
        verify(storageService, never()).create(anyString());
    }

    @Test
    void wholeFileShaMismatchMarksTaskFailedAndDeletesOnlyAttemptObjects() throws Exception {
        byte[] content = "helloworld".getBytes(StandardCharsets.UTF_8);
        UploadTaskDO initial = uploadingTask(0);
        initial.setTotalSize((long) content.length);
        initial.setExpectedSha256(sha256("different-expected"));
        FileChunkDO first = chunk(0, "chunks/77/0/a.part", sha256("hello"));
        FileChunkDO second = chunk(1, "chunks/77/1/b.part", sha256("world"));

        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenReturn(initial);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(first, second));
        when(storageService.open("chunks/77/0/a.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
        when(storageService.open("chunks/77/1/b.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("world".getBytes(StandardCharsets.UTF_8)));
        AtomicInteger status = new AtomicInteger(1);
        AtomicInteger version = new AtomicInteger(0);
        AtomicInteger updateCalls = new AtomicInteger();
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID)).thenAnswer(invocation ->
                copyTask(initial, status.get(), version.get()));
        when(uploadTaskMapper.update(any(), any())).thenAnswer(invocation -> {
            if (updateCalls.incrementAndGet() == 1) {
                status.set(2);
                version.set(1);
            } else {
                status.set(4);
                version.set(2);
            }
            return 1;
        });
        AtomicReference<String> createdPath = new AtomicReference<>();
        when(storageService.create(anyString(), any(Runnable.class))).thenAnswer(invocation -> {
            createdPath.set(invocation.getArgument(0));
            return new ByteArrayOutputStream();
        });

        assertThatThrownBy(() -> service.merge(
                UPLOAD_ID,
                new UploadDtos.MergeRequest(),
                "sha-mismatch"
        )).isInstanceOfSatisfying(BizException.class, error ->
                assertThat(error.getCode()).isEqualTo(422));

        verify(fileMapper, never()).insert(any(FileDO.class));
        verify(storageService).delete(createdPath.get());
        verify(storageService).delete("chunks/77/0/a.part");
        verify(storageService).delete("chunks/77/1/b.part");
    }

    @Test
    void reclaimAfterClaimLossCannotPersistFileOrChangeTask() throws Exception {
        byte[] content = "helloworld".getBytes(StandardCharsets.UTF_8);
        UploadTaskDO initial = uploadingTask(0);
        initial.setTotalSize((long) content.length);
        initial.setExpectedSha256(sha256(content));
        FileChunkDO first = chunk(0, "chunks/77/0/a.part", sha256("hello"));
        FileChunkDO second = chunk(1, "chunks/77/1/b.part", sha256("world"));

        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenReturn(initial);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(first, second));
        when(storageService.open("chunks/77/0/a.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
        when(storageService.open("chunks/77/1/b.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream("world".getBytes(StandardCharsets.UTF_8)));
        AtomicInteger lockReads = new AtomicInteger();
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID)).thenAnswer(invocation -> {
            if (lockReads.incrementAndGet() == 1) {
                return copyTask(initial, 1, 0);
            }
            // 模拟超时恢复后新请求已经重新认领成 version=2。
            return copyTask(initial, 2, 2);
        });
        when(uploadTaskMapper.update(any(), any())).thenReturn(1);
        AtomicReference<String> createdPath = new AtomicReference<>();
        when(storageService.create(anyString(), any(Runnable.class))).thenAnswer(invocation -> {
            createdPath.set(invocation.getArgument(0));
            return new ByteArrayOutputStream();
        });

        assertThatThrownBy(() -> service.merge(
                UPLOAD_ID,
                new UploadDtos.MergeRequest(),
                "lost-claim"
        )).isInstanceOfSatisfying(BizException.class, error -> {
            assertThat(error.getCode()).isEqualTo(409);
            assertThat(error.getData()).isEqualTo(Map.of("reason", "upload-state-changed"));
        });

        verify(fileMapper, never()).insert(any(FileDO.class));
        verify(fileMapper, never()).selectList(any());
        verify(uploadTaskMapper).update(any(), any());
        verify(storageService).delete(createdPath.get());
        verify(storageService, never()).delete("chunks/77/0/a.part");
        verify(storageService, never()).delete("chunks/77/1/b.part");
    }

    @Test
    void objectStorageCloseUploadLosesClaimBeforeFinalization() {
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        UploadTaskDO initial = uploadingTask(0);
        initial.setTotalSize((long) content.length);
        initial.setTotalChunks(1);
        initial.setExpectedSha256(sha256(content));
        FileChunkDO first = chunk(0, "chunks/77/0/a.part", sha256(content));
        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenReturn(initial);
        when(fileChunkMapper.selectList(any())).thenReturn(List.of(first));
        when(storageService.open("chunks/77/0/a.part"))
                .thenAnswer(invocation -> new ByteArrayInputStream(content));
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID))
                .thenReturn(copyTask(initial, 1, 0));
        AtomicInteger updates = new AtomicInteger();
        when(uploadTaskMapper.update(any(), any())).thenAnswer(invocation ->
                updates.incrementAndGet() == 1 ? 1 : 0
        );
        AtomicReference<String> createdPath = new AtomicReference<>();
        AtomicReference<Runnable> storageProgress = new AtomicReference<>();
        when(storageService.create(anyString(), any(Runnable.class))).thenAnswer(invocation -> {
            createdPath.set(invocation.getArgument(0));
            storageProgress.set(invocation.getArgument(1));
            return new ByteArrayOutputStream() {
                @Override
                public void close() throws IOException {
                    try {
                        storageProgress.get().run();
                    } catch (RuntimeException exception) {
                        throw new IOException("对象存储 close 阶段上传失败", exception);
                    }
                }
            };
        });

        assertThatThrownBy(() -> service.merge(
                UPLOAD_ID,
                new UploadDtos.MergeRequest(),
                "close-progress-claim-loss"
        )).isInstanceOfSatisfying(BizException.class, error -> {
            assertThat(error.getCode()).isEqualTo(409);
            assertThat(error.getData()).isEqualTo(Map.of("reason", "upload-state-changed"));
        });

        verify(fileMapper, never()).insert(any(FileDO.class));
        verify(storageService).delete(createdPath.get());
    }

    @Test
    void concurrentStaleProgressRecoveryAlwaysReturnsFreshTaskState() throws Exception {
        UploadTaskDO stale = uploadingTask(1);
        stale.setStatus(2);
        stale.setUpdatedAt(LocalDateTime.of(2026, 12, 17, 10, 0));
        AtomicInteger reads = new AtomicInteger();
        CountDownLatch bothInitialReads = new CountDownLatch(2);
        CountDownLatch allowInitialReadsToReturn = new CountDownLatch(1);
        when(uploadTaskMapper.selectById(UPLOAD_ID)).thenAnswer(invocation -> {
            if (reads.incrementAndGet() <= 2) {
                bothInitialReads.countDown();
                assertThat(allowInitialReadsToReturn.await(10, TimeUnit.SECONDS)).isTrue();
                return copyTask(stale, 2, 1);
            }
            return copyTask(stale, 1, 2);
        });
        when(uploadTaskMapper.selectByIdForUpdate(UPLOAD_ID))
                .thenAnswer(invocation -> copyTask(stale, 2, 1));
        AtomicBoolean recovered = new AtomicBoolean();
        when(uploadTaskMapper.update(any(), any())).thenAnswer(invocation ->
                recovered.compareAndSet(false, true) ? 1 : 0
        );
        when(fileChunkMapper.selectList(any())).thenReturn(List.of());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<UploadDtos.ProgressResponse> first = executor.submit(() -> service.progress(UPLOAD_ID));
            Future<UploadDtos.ProgressResponse> second = executor.submit(() -> service.progress(UPLOAD_ID));
            assertThat(bothInitialReads.await(10, TimeUnit.SECONDS)).isTrue();
            allowInitialReadsToReturn.countDown();

            assertThat(first.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("UPLOADING");
            assertThat(second.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("UPLOADING");
        } finally {
            allowInitialReadsToReturn.countDown();
            executor.shutdownNow();
        }
    }

    private UploadDtos.InitRequest initRequest(String name, String sha) {
        UploadDtos.InitRequest request = new UploadDtos.InitRequest();
        request.setFileName(name);
        request.setTotalSize(10L);
        request.setChunkSize(1024);
        request.setSha256(sha);
        return request;
    }

    private UploadTaskDO uploadingTask(int version) {
        UploadTaskDO task = new UploadTaskDO();
        task.setId(UPLOAD_ID);
        task.setUploaderId(USER_ID);
        task.setFileName("report.txt");
        task.setTotalSize(10L);
        task.setChunkSize(5 * 1024 * 1024);
        task.setTotalChunks(2);
        task.setUploadedChunks(2);
        task.setExpectedSha256(sha256("helloworld"));
        task.setStatus(1);
        task.setVersion(version);
        task.setDeleted(0);
        task.setCreatedAt(LocalDateTime.of(2026, 12, 17, 11, 0));
        task.setUpdatedAt(LocalDateTime.of(2026, 12, 17, 11, 0));
        task.setExpireAt(LocalDateTime.of(2026, 12, 18, 11, 0));
        return task;
    }

    private UploadTaskDO copyTask(UploadTaskDO source, int status, int version) {
        UploadTaskDO copy = uploadingTask(version);
        copy.setTotalSize(source.getTotalSize());
        copy.setExpectedSha256(source.getExpectedSha256());
        copy.setFileName(source.getFileName());
        copy.setStatus(status);
        copy.setFileId(source.getFileId());
        return copy;
    }

    private FileChunkDO chunk(int index, String path, String contentOrHash) {
        FileChunkDO chunk = new FileChunkDO();
        chunk.setId((long) (index + 1));
        chunk.setUploadId(UPLOAD_ID);
        chunk.setChunkIndex(index);
        chunk.setChunkPath(path);
        chunk.setChunkSize(5);
        chunk.setSha256(contentOrHash.length() == 64 ? contentOrHash : sha256(contentOrHash));
        chunk.setStatus(1);
        chunk.setDeleted(0);
        chunk.setVersion(0);
        return chunk;
    }

    private FileDO file(Long uploaderId, int deleted, String path) {
        FileDO file = new FileDO();
        file.setId(9L);
        file.setUploaderId(uploaderId);
        file.setDeleted(deleted);
        file.setStoragePath(path);
        file.setSha256(sha256("file"));
        file.setStorageType(2);
        file.setVersion(0);
        return file;
    }

    private String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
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
}

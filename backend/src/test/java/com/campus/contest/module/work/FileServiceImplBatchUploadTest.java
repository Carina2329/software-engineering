package com.campus.contest.module.work;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.module.work.dto.FileUploadResult;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.service.impl.FileServiceImpl;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.StorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileServiceImplBatchUploadTest {

    private static final Long USER_ID = 7L;
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-17T04:00:00Z"),
            TimeConfig.BUSINESS_ZONE
    );

    @Mock
    private StorageService storageService;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private WorkFileMapper workFileMapper;
    @Mock
    private FileMapper fileMapper;

    private FileServiceImpl service;

    @BeforeAll
    static void initializeTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, FileDO.class);
    }

    @BeforeEach
    void setUp() {
        service = new FileServiceImpl(
                storageService,
                currentUserProvider,
                workFileMapper,
                TestInfrastructure.transactionTemplate(),
                CLOCK
        );
        ReflectionTestUtils.setField(service, "baseMapper", fileMapper);
        lenient().when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        lenient().when(storageService.type()).thenReturn(2);
    }

    @Test
    void oneConflictingFileDoesNotRollbackOtherFilesInBatch() throws Exception {
        MultipartFile conflictFile = file("same.pdf", "same");
        MultipartFile goodFile = file("good.pdf", "good");
        when(storageService.store(conflictFile)).thenReturn("files/staged-conflict");
        when(storageService.store(goodFile)).thenReturn("files/staged-good");

        AtomicInteger selectCalls = new AtomicInteger();
        when(fileMapper.selectList(any())).thenAnswer(invocation -> {
            if (selectCalls.incrementAndGet() == 1) {
                FileDO conflict = existingFile(8L, 0, "files/existing");
                conflict.setUploaderId(USER_ID + 1);
                return List.of(conflict);
            }
            return List.of();
        });
        when(fileMapper.insert(any(FileDO.class))).thenAnswer(invocation -> {
            FileDO file = invocation.getArgument(0);
            file.setId(10L);
            return 1;
        });

        List<FileUploadResult> results = service.batchUpload(
                List.of(conflictFile, goodFile),
                "WORK"
        );

        assertThat(results).hasSize(2);
        assertThat(results.get(0).isSuccess()).isFalse();
        assertThat(results.get(0).getError()).contains("文件内容与现有记录冲突");
        assertThat(results.get(1).isSuccess()).isTrue();
        assertThat(results.get(1).getFileId()).isEqualTo("10");
        verify(storageService).delete("files/staged-conflict");
        verify(storageService, never()).delete("files/staged-good");
    }

    @Test
    void sameUploaderDeletedFileIsRestoredWithNewStoragePath() throws Exception {
        MultipartFile input = file("restored.pdf", "content");
        when(storageService.store(input)).thenReturn("files/staged-restored");
        when(fileMapper.selectList(any())).thenReturn(
                List.of(existingFile(8L, 1, "files/deleted-old"))
        );
        when(fileMapper.update(any(), any())).thenReturn(1);

        FileUploadResult result = service.batchUpload(List.of(input), "WORK").get(0);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getFileId()).isEqualTo("8");
        assertThat(result.getPath()).isEqualTo("files/staged-restored");
        verify(fileMapper).update(any(), any());
        verify(storageService, never()).delete("files/staged-restored");
    }

    @Test
    void duplicateKeyExceptionIsRetriedInFreshResolutionAndReusesOwnFile() throws Exception {
        MultipartFile input = file("own.pdf", "same");
        when(storageService.store(input)).thenReturn("files/staged-retry");
        AtomicInteger selectCalls = new AtomicInteger();
        when(fileMapper.selectList(any())).thenAnswer(invocation -> {
            if (selectCalls.incrementAndGet() == 1) {
                return List.of();
            }
            return List.of(existingFile(8L, 0, "files/winner"));
        });
        when(fileMapper.insert(any(FileDO.class)))
                .thenThrow(new DuplicateKeyException("uk_file_sha256_storage"));

        FileUploadResult result = service.batchUpload(List.of(input), "WORK").get(0);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.isDuplicated()).isTrue();
        assertThat(result.getFileId()).isEqualTo("8");
        verify(storageService).delete("files/staged-retry");
    }

    @Test
    void exhaustedConcurrentConflictReturnsControlledMessageAndCleansStagedObject() throws Exception {
        MultipartFile input = file("exhausted.pdf", "same");
        when(storageService.store(input)).thenReturn("files/staged-exhausted");
        when(fileMapper.selectList(any())).thenReturn(List.of());
        when(fileMapper.insert(any(FileDO.class)))
                .thenThrow(new DuplicateKeyException("uk_file_sha256_storage"));

        FileUploadResult result = service.batchUpload(List.of(input), "WORK").get(0);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getError())
                .isEqualTo("文件内容与现有记录冲突，当前无法继续上传")
                .doesNotContain("uk_file_sha256_storage")
                .doesNotContain("DuplicateKey");
        verify(fileMapper, org.mockito.Mockito.times(5)).insert(any(FileDO.class));
        verify(storageService).delete("files/staged-exhausted");
    }

    private MultipartFile file(String name, String content) throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        lenient().when(file.getOriginalFilename()).thenReturn(name);
        lenient().when(file.getName()).thenReturn("files");
        lenient().when(file.getSize()).thenReturn((long) content.length());
        lenient().when(file.isEmpty()).thenReturn(false);
        lenient().when(file.getContentType()).thenReturn("application/pdf");
        lenient().when(file.getInputStream()).thenAnswer(invocation ->
                new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
        return file;
    }

    private FileDO existingFile(Long id, int deleted, String path) {
        FileDO file = new FileDO();
        file.setId(id);
        file.setUploaderId(USER_ID);
        file.setOriginalName("same.pdf");
        file.setFileSize(4L);
        file.setStorageType(2);
        file.setStoragePath(path);
        file.setSha256(sha256("same"));
        file.setDeleted(deleted);
        file.setVersion(0);
        return file;
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}

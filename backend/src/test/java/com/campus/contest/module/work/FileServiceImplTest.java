package com.campus.contest.module.work;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.TestInfrastructure;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.mapper.FileMapper;
import com.campus.contest.module.work.mapper.WorkFileMapper;
import com.campus.contest.module.work.service.impl.FileServiceImpl;
import com.campus.contest.config.TimeConfig;
import com.campus.contest.security.CurrentUserProvider;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileServiceImplTest {

    private static final Long USER_ID = 7L;
    private static final Long FILE_ID = 9L;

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
                Clock.fixed(Instant.parse("2026-12-17T04:00:00Z"), TimeConfig.BUSINESS_ZONE)
        );
        ReflectionTestUtils.setField(service, "baseMapper", fileMapper);
    }

    @Test
    void referencedWorkFileCannotBeDeletedOrRemovedFromStorage() {
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(fileMapper.selectById(FILE_ID)).thenReturn(file());
        when(workFileMapper.countByFileId(FILE_ID)).thenReturn(1L);

        assertThatThrownBy(() -> service.deleteUnreferenced(FILE_ID))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.getCode()).isEqualTo(
                                ErrorCode.BUSINESS_CONFLICT.getCode()
                        ));
        verify(fileMapper, never()).update(any(), any());
        verify(storageService, never()).delete(any());
    }

    @Test
    void unreferencedOwnFileIsSoftDeletedAndStorageIsCleaned() {
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
        when(fileMapper.selectById(FILE_ID)).thenReturn(file());
        when(workFileMapper.countByFileId(FILE_ID)).thenReturn(0L);
        when(fileMapper.update(any(), any())).thenReturn(1);

        service.deleteUnreferenced(FILE_ID);

        verify(fileMapper).update(any(), any());
        verify(storageService).delete("files/demo.pdf");
    }

    private FileDO file() {
        FileDO file = new FileDO();
        file.setId(FILE_ID);
        file.setUploaderId(USER_ID);
        file.setStoragePath("files/demo.pdf");
        file.setDeleted(0);
        file.setVersion(0);
        return file;
    }
}

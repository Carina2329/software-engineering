package com.campus.contest.module.work;

import com.campus.contest.common.BizException;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.service.impl.WorkFileContentValidator;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkFileContentValidatorTest {

    @Mock
    private StorageService storageService;

    private WorkFileContentValidator validator;

    @BeforeEach
    void setUp() {
        validator = new WorkFileContentValidator(storageService);
    }

    @Test
    void acceptsKnownPdfSignatureAndMime() {
        FileDO file = file("work.pdf", "application/pdf");
        when(storageService.open("work.pdf")).thenReturn(
                new ByteArrayInputStream("%PDF-1.7\n".getBytes())
        );

        assertThatCode(() ->
                validator.validate(file, "pdf", 10_000)
        ).doesNotThrowAnyException();
    }

    @Test
    void rejectsUnknownExtensionEvenWhenConfigured() {
        FileDO file = file("work.exe", "application/octet-stream");
        when(storageService.open("work.exe")).thenReturn(
                new ByteArrayInputStream(new byte[]{'M', 'Z', 0, 0})
        );

        assertThatThrownBy(() ->
                validator.validate(file, "exe", 10_000)
        ).isInstanceOf(BizException.class)
                .hasMessageContaining("文件内容与扩展名不匹配");
    }

    @Test
    void rejectsMimeThatDoesNotMatchExtension() {
        FileDO file = file("work.pdf", "text/plain");

        assertThatThrownBy(() ->
                validator.validate(file, "pdf", 10_000)
        ).isInstanceOf(BizException.class)
                .hasMessageContaining("MIME 类型与扩展名不匹配");
    }

    private FileDO file(String name, String mimeType) {
        FileDO file = new FileDO();
        file.setId(1L);
        file.setOriginalName(name);
        file.setMimeType(mimeType);
        file.setFileSize(10L);
        file.setStoragePath(name);
        file.setDeleted(0);
        return file;
    }
}

package com.campus.contest.module.work;

import com.campus.contest.module.work.controller.FileController;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.service.FileAccessGuard;
import com.campus.contest.module.work.service.FileService;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class FileControllerTest {

    @Mock private FileService fileService;
    @Mock private StorageService storageService;
    @Mock private FileAccessGuard fileAccessGuard;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                new FileController(fileService, storageService, fileAccessGuard)
        ).build();
    }

    @Test
    @DisplayName("EP-050 盲评评委下载响应头使用匿名文件名")
    void blindReviewerDownloadHeaderUsesAnonymousName() throws Exception {
        FileDO file = file();
        byte[] bytes = "%PDF".getBytes(StandardCharsets.UTF_8);
        when(fileService.getById(9L)).thenReturn(file);
        when(fileAccessGuard.requireDownloadable(file)).thenReturn("盲评附件-9.pdf");
        when(storageService.open("files/review.pdf")).thenReturn(new ByteArrayInputStream(bytes));

        mockMvc.perform(get("/api/v1/files/9/content"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Content-Disposition",
                        "attachment; filename*=UTF-8''"
                                + encode("盲评附件-9.pdf")
                ))
                .andExpect(content().bytes(bytes));
    }

    @Test
    @DisplayName("EP-050 非盲评访问仍保留原始文件名")
    void nonBlindDownloadHeaderKeepsOriginalName() throws Exception {
        FileDO file = file();
        byte[] bytes = "%PDF".getBytes(StandardCharsets.UTF_8);
        when(fileService.getById(9L)).thenReturn(file);
        when(fileAccessGuard.requireDownloadable(file)).thenReturn(file.getOriginalName());
        when(storageService.open("files/review.pdf")).thenReturn(new ByteArrayInputStream(bytes));

        mockMvc.perform(get("/api/v1/files/9/content"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Content-Disposition",
                        "attachment; filename*=UTF-8''"
                                + encode("真实作者-论文.pdf")
                ));
    }

    private FileDO file() {
        FileDO file = new FileDO();
        file.setId(9L);
        file.setOriginalName("真实作者-论文.pdf");
        file.setMimeType("application/pdf");
        file.setFileSize(4L);
        file.setStoragePath("files/review.pdf");
        file.setDeleted(0);
        return file;
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}

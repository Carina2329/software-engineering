package com.campus.contest.module.work;

import com.campus.contest.module.work.controller.WorkSubmissionController;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.service.WorkSubmissionService;
import com.campus.contest.module.work.vo.WorkSubmissionDetailVO;
import com.campus.contest.module.work.vo.WorkSubmissionPageVO;
import com.campus.contest.module.work.vo.WorkSubmissionVersionVO;
import com.campus.contest.module.work.vo.WorkMaterialFilesVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class WorkSubmissionControllerTest {

    @Mock
    private WorkSubmissionService submissionService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new WorkSubmissionController(submissionService))
                .build();
    }

    @Test
    void listBindsOptionalTeamFilter() throws Exception {
        when(submissionService.list(eq(30L), any()))
                .thenReturn(new WorkSubmissionPageVO(List.of(), 0, 1, 20, false));

        mockMvc.perform(get("/api/v1/editions/30/submissions")
                        .queryParam("team_id", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        ArgumentCaptor<WorkSubmissionPageQuery> captor =
                ArgumentCaptor.forClass(WorkSubmissionPageQuery.class);
        verify(submissionService).list(eq(30L), captor.capture());
        assertThat(captor.getValue().getTeamId()).isEqualTo("10");
    }

    @Test
    void createsDraftWithIdempotencyHeader() throws Exception {
        when(submissionService.create(eq(10L), any(), eq("work-create")))
                .thenReturn(new WorkSubmissionVersionVO("20", "DRAFT", 0, 1, 3));

        mockMvc.perform(post("/api/v1/teams/10/submissions")
                        .header("Idempotency-Key", "work-create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "work_title": "作品标题",
                                  "summary": "作品说明"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.version_no").value(1));
    }

    @Test
    void submitUsesVersionBodyAndNoContentFields() throws Exception {
        when(submissionService.submit(20L, 4, "work-submit"))
                .thenReturn(new WorkSubmissionVersionVO("20", "SUBMITTED", 5, 1));

        mockMvc.perform(post("/api/v1/submissions/20/submit")
                        .header("Idempotency-Key", "work-submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version": 4}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        verify(submissionService).submit(20L, 4, "work-submit");
    }

    @Test
    void replacesAndRemovesMaterialFiles() throws Exception {
        when(submissionService.setFiles(eq(20L), eq(30L), any(), eq("file-set")))
                .thenReturn(new WorkMaterialFilesVO("20", "30", List.of("9"), 5));
        when(submissionService.removeFile(20L, 30L, 9L, 5, "file-remove"))
                .thenReturn(new WorkMaterialFilesVO("20", "30", List.of(), 6));

        mockMvc.perform(put("/api/v1/submissions/20/materials/30/files")
                        .header("Idempotency-Key", "file-set")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"file_ids": ["9"], "version": 4}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(5));

        mockMvc.perform(delete("/api/v1/submissions/20/materials/30/files/9")
                        .queryParam("version", "5")
                        .header("Idempotency-Key", "file-remove"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(6));
    }

    @Test
    void detailReturnsOnlyContractFieldsProducedByService() throws Exception {
        WorkSubmissionDetailVO detail = new WorkSubmissionDetailVO(
                "20",
                "10",
                "30",
                "40",
                1,
                "SUBMITTED",
                "作品标题",
                "说明",
                "50",
                "赛道A",
                "NO_TOPIC",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                OffsetDateTime.parse("2026-12-06T12:00:00+08:00"),
                OffsetDateTime.parse("2026-12-06T12:00:00+08:00"),
                null,
                2,
                false,
                false,
                false
        );
        when(submissionService.detail(20L)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/submissions/20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registration_id").value("40"))
                .andExpect(jsonPath("$.data.track_name_snapshot").value("赛道A"));
    }
}

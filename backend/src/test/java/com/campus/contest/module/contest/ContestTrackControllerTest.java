package com.campus.contest.module.contest;

import com.campus.contest.module.contest.controller.ContestTrackController;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.service.ContestTrackService;
import com.campus.contest.module.contest.vo.ContestTrackVersionVO;
import com.campus.contest.module.contest.vo.ContestTrackVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ContestTrackControllerTest {

    @Mock
    private ContestTrackService trackService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new ContestTrackController(trackService))
                .build();
    }

    @Test
    void studentTrackListBindsEditionAndReturnsVisibleTracks() throws Exception {
        when(trackService.listStudentTracks(31L)).thenReturn(List.of(
                new ContestTrackVO(
                        "601", "31", "赛道A", null, "NO_TOPIC",
                        null, null, null, 0, 1, false, true, 0, 0
                )
        ));

        mockMvc.perform(get("/api/v1/editions/31/tracks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].track_name").value("赛道A"))
                .andExpect(jsonPath("$.data[0].is_default").value(false));

        verify(trackService).listStudentTracks(31L);
    }

    @Test
    void createsTrackWithSnakeCasePayloadAndIdempotencyHeader() throws Exception {
        when(trackService.createTrack(
                eq(31L),
                org.mockito.ArgumentMatchers.any(),
                eq("track-key")
        )).thenReturn(new ContestTrackVersionVO("601", 0));

        mockMvc.perform(post("/api/v1/editions/31/tracks")
                        .header("Idempotency-Key", "track-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "track_name": "赛道A",
                                  "track_description": "说明",
                                  "topic_mode": "PRESET_TOPICS",
                                  "max_teams": 5,
                                  "visible": 1
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value("601"))
                .andExpect(jsonPath("$.data.version").value(0));

        ArgumentCaptor<ContestTrackCreateRequest> captor =
                ArgumentCaptor.forClass(ContestTrackCreateRequest.class);
        verify(trackService).createTrack(eq(31L), captor.capture(), eq("track-key"));
        assertThat(captor.getValue().getTrackName()).isEqualTo("赛道A");
        assertThat(captor.getValue().getTopicMode()).isEqualTo("PRESET_TOPICS");
        assertThat(captor.getValue().getMaxTeams()).isEqualTo(5);
    }

    @Test
    void createsTopicUnderTrack() throws Exception {
        when(trackService.createTopic(
                eq(601L),
                org.mockito.ArgumentMatchers.any(),
                eq("topic-key")
        )).thenReturn(new com.campus.contest.module.contest.vo.ContestTopicVersionVO("701", 0));

        mockMvc.perform(post("/api/v1/tracks/601/topics")
                        .header("Idempotency-Key", "topic-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "topic_code": "T-001",
                                  "topic_name": "固定赛题一",
                                  "topic_description": "说明"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value("701"));
    }

    @Test
    void patchTrackKeepsExplicitNullMaxTeams() throws Exception {
        when(trackService.updateTrack(
                eq(601L),
                org.mockito.ArgumentMatchers.any(),
                eq("track-unlimited")
        )).thenReturn(new ContestTrackVersionVO("601", 1));

        mockMvc.perform(patch("/api/v1/tracks/601")
                        .header("Idempotency-Key", "track-unlimited")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": 0,
                                  "max_teams": null
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        ArgumentCaptor<ContestTrackUpdateRequest> captor =
                ArgumentCaptor.forClass(ContestTrackUpdateRequest.class);
        verify(trackService).updateTrack(eq(601L), captor.capture(), eq("track-unlimited"));
        assertThat(captor.getValue().isMaxTeamsPresent()).isTrue();
        assertThat(captor.getValue().getMaxTeams()).isNull();
    }
}

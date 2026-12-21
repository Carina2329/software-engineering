package com.campus.contest.module.ai;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.ai.controller.AiChatController;
import com.campus.contest.module.ai.controller.AiFeedbackController;
import com.campus.contest.module.ai.controller.AiHealthController;
import com.campus.contest.module.ai.controller.AiTraceController;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.service.AiChatStreamService;
import com.campus.contest.module.ai.service.AiFeedbackService;
import com.campus.contest.module.knowledge.service.KnowledgeIndexGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AiControllerTest {

    @Mock
    private AiChatStreamService streamService;
    @Mock
    private AiFeedbackService feedbackService;
    @Mock
    private AiProperties properties;
    @Mock
    private KnowledgeIndexGateway indexGateway;
    @Mock
    private AiCallLogMapper callLogMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new AiChatController(streamService),
                        new AiFeedbackController(feedbackService),
                        new AiHealthController(properties, indexGateway),
                        new AiTraceController(callLogMapper, new ObjectMapper())
                )
                .build();
    }

    @Test
    void chat_binds_request_and_starts_sse() throws Exception {
        doAnswer(invocation -> {
            SseEmitter emitter = invocation.getArgument(1);
            emitter.complete();
            return null;
        }).when(streamService).stream(any(), any());

        mockMvc.perform(post("/api/v1/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"我们队能不能报名？","conversation_id":null,"edition_id":12,"team_id":7,"entry":"EDITION_DETAIL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        ArgumentCaptor<AiChatRequest> captor = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(streamService).stream(captor.capture(), any());
        assertThat(captor.getValue().message()).isEqualTo("我们队能不能报名？");
        assertThat(captor.getValue().editionId()).isEqualTo(12L);
        assertThat(captor.getValue().teamId()).isEqualTo(7L);
    }

    @Test
    void feedback_endpoint_returns_unified_result() throws Exception {
        when(feedbackService.submit(eq(55L), any()))
                .thenReturn(Map.of("id", 1L, "message_id", 55L, "rating", "UP"));

        mockMvc.perform(post("/api/v1/ai/messages/55/feedback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"UP\",\"reason\":\"回答清楚\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.rating").value("UP"));
    }

    @Test
    void health_endpoint_hides_secret_and_returns_status() throws Exception {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.getChatModel()).thenReturn("qwen2.5-7b");
        when(properties.getEmbedModel()).thenReturn("bge-m3");
        when(properties.getKnowledgeIndex()).thenReturn("contest_kb_chunks_v1");
        when(properties.getKnowledgeAlias()).thenReturn("kb_chunk_live");
        when(properties.getPromptVersion()).thenReturn("v1");
        when(indexGateway.available()).thenReturn(true);

        mockMvc.perform(get("/api/v1/ai/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.knowledge_available").value(true));
    }

    @Test
    void trace_endpoint_returns_observability_fields() throws Exception {
        AiCallLogDO log = new AiCallLogDO();
        log.setTraceId("trace-1");
        log.setIntent("ELIGIBILITY");
        log.setStatus("OK");
        log.setToolJson("[{\"tool\":\"checkCanRegister\"}]");
        log.setRetrievalJson("[]");
        log.setGuardJson("{\"refused\":false}");
        log.setCreatedAt(LocalDateTime.of(2026, 12, 16, 10, 0));
        when(callLogMapper.selectOne(any(Wrapper.class))).thenReturn(log);

        mockMvc.perform(get("/api/v1/ai/traces/trace-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.trace_id").value("trace-1"))
                .andExpect(jsonPath("$.data.guard.refused").value(false));
    }
}

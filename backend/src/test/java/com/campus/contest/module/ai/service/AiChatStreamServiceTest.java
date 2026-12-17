package com.campus.contest.module.ai.service;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import com.campus.contest.module.ai.tool.AiTeamResolver;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiChatStreamServiceTest {

    @Mock
    private AiProperties properties;
    @Mock
    private AiAssistantOrchestrator orchestrator;
    @Mock
    private AiRateLimiter rateLimiter;
    @Mock
    private LocalConcurrencyLimiter concurrencyLimiter;
    @Mock
    private AiMessageMapper messageMapper;
    @Mock
    private AiCallLogMapper callLogMapper;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private ExecutorService aiExecutor;
    @Mock
    private EditionService editionService;
    @Mock
    private AiTeamResolver teamResolver;

    private AiChatStreamService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        service = new AiChatStreamService(
                properties,
                orchestrator,
                rateLimiter,
                concurrencyLimiter,
                messageMapper,
                callLogMapper,
                currentUserProvider,
                objectMapper,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai")),
                aiExecutor,
                editionService,
                teamResolver
        );
        when(currentUserProvider.requireUserId()).thenReturn(1001L);
        when(concurrencyLimiter.tryAcquire()).thenReturn(true);
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(aiExecutor).submit(any(Runnable.class));
    }

    @Test
    void call_log_is_persisted_after_first_byte_with_real_first_byte_ms() throws Exception {
        AiTurn turn = new AiTurn(
                "trace-1", 1001L, "conv-1", 9001L, AiIntent.RULE_QA,
                "第一句回答\n第二句回答", List.of(), Map.of("edition_name", "2026 赛季"),
                null, new GuardStats(0, 0, 2, 0, 0, false, true, List.of(), 0),
                false, false, null, "OK", null, "qwen2.5-7b",
                100, 30, 300L, 0L, 500L, "[]", "[]", "v1", List.of()
        );
        when(orchestrator.answer(any(AiChatRequest.class), any(), org.mockito.ArgumentMatchers.eq(false)))
                .thenReturn(turn);

        SseEmitter emitter = mock(SseEmitter.class);
        service.stream(new AiChatRequest("报名截止时间", null, null, null, "EDITION_DETAIL"), emitter);

        InOrder order = inOrder(emitter, callLogMapper);
        order.verify(emitter, atLeastOnce()).send(any(SseEmitter.SseEventBuilder.class));
        order.verify(callLogMapper).insert(any(AiCallLogDO.class));

        ArgumentCaptor<AiCallLogDO> captor = ArgumentCaptor.forClass(AiCallLogDO.class);
        verify(callLogMapper).insert(captor.capture());
        AiCallLogDO persisted = captor.getValue();
        assertThat(persisted.getTraceId()).isEqualTo("trace-1");
        assertThat(persisted.getFirstByteMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        assertThat(persisted.getTotalMs()).isNotNull().isGreaterThanOrEqualTo(persisted.getFirstByteMs());
    }
}

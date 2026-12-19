package com.campus.contest.module.ai.service;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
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
    private TransactionTemplate transactionTemplate;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private ExecutorService aiExecutor;
    @Mock
    private ScheduledExecutorService aiQueueTimeoutScheduler;
    @Mock
    private EditionService editionService;
    @Mock
    private AiTeamResolver teamResolver;

    private Future<?> executorFuture;
    private ScheduledFuture<?> queueTimeoutFuture;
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
                transactionTemplate,
                currentUserProvider,
                objectMapper,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai")),
                aiExecutor,
                aiQueueTimeoutScheduler,
                editionService,
                teamResolver
        );
        executorFuture = mock(Future.class);
        queueTimeoutFuture = mock(ScheduledFuture.class);
        when(currentUserProvider.requireUserId()).thenReturn(1001L);
        when(concurrencyLimiter.queueTimeoutMillis()).thenReturn(15_000L);
        lenient().when(concurrencyLimiter.tryAcquire(anyLong())).thenReturn(true);
        lenient().doAnswer(invocation -> {
            java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action =
                    invocation.getArgument(0);
            action.accept(mock(org.springframework.transaction.TransactionStatus.class));
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
        org.mockito.Mockito.doReturn(queueTimeoutFuture).when(aiQueueTimeoutScheduler)
                .schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return executorFuture;
        }).when(aiExecutor).submit(any(Runnable.class));
    }

    @Test
    void call_log_is_persisted_after_first_byte_with_real_first_byte_ms() throws Exception {
        when(orchestrator.answer(any(AiChatRequest.class), any(), eq(false)))
                .thenReturn(turn("trace-1", "OK", null));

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

    @Test
    void user_message_is_masked_before_persist() throws Exception {
        when(orchestrator.answer(any(AiChatRequest.class), any(), eq(false)))
                .thenReturn(turn("trace-mask", "OK", null));

        SseEmitter emitter = mock(SseEmitter.class);
        service.stream(new AiChatRequest(
                "手机号 13800138000，邮箱 student@example.com，学号 20231234", null, null, null,
                "EDITION_DETAIL"), emitter);

        ArgumentCaptor<AiMessageDO> captor = ArgumentCaptor.forClass(AiMessageDO.class);
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        String userContent = captor.getAllValues().stream()
                .filter(item -> "USER".equals(item.getRole()))
                .map(AiMessageDO::getContent)
                .findFirst()
                .orElseThrow();
        assertThat(userContent).doesNotContain("13800138000", "student@example.com", "20231234");
        assertThat(userContent).contains("1**********", "***@***", "********");
    }

    @Test
    void queue_timeout_degrades_before_model_call() {
        when(concurrencyLimiter.tryAcquire(anyLong())).thenReturn(false);
        when(orchestrator.answer(any(AiChatRequest.class), any(), eq(true)))
                .thenReturn(turn("trace-2", "DEGRADED", "MODEL_DISABLED"));

        SseEmitter emitter = mock(SseEmitter.class);
        service.stream(new AiChatRequest("报名截止时间", null, null, null, "EDITION_DETAIL"), emitter);

        ArgumentCaptor<AiCallLogDO> captor = ArgumentCaptor.forClass(AiCallLogDO.class);
        verify(callLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("DEGRADED");
        // 并发许可按剩余排队预算获取：入队后最多等待 15 秒预算。
        verify(concurrencyLimiter).tryAcquire(anyLong());
    }

    @Test
    void queue_wait_timeout_degrades_without_waiting_for_worker() throws Exception {
        // 模拟任务仍在队列中未开始执行（submit 只返回 Future，不执行任务）。
        org.mockito.Mockito.doReturn(executorFuture).when(aiExecutor).submit(any(Runnable.class));

        SseEmitter emitter = mock(SseEmitter.class);
        service.stream(new AiChatRequest("报名截止时间", null, null, null, "EDITION_DETAIL"), emitter);

        ArgumentCaptor<Runnable> timeoutTask = ArgumentCaptor.forClass(Runnable.class);
        verify(aiQueueTimeoutScheduler).schedule(timeoutTask.capture(), anyLong(), any(TimeUnit.class));
        timeoutTask.getValue().run();

        verify(executorFuture).cancel(true);
        verify(emitter, atLeastOnce()).send(any(SseEmitter.SseEventBuilder.class));
        ArgumentCaptor<AiCallLogDO> captor = ArgumentCaptor.forClass(AiCallLogDO.class);
        verify(callLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("DEGRADED");
    }

    @Test
    void disconnect_cancels_background_task() {
        when(orchestrator.answer(any(AiChatRequest.class), any(), eq(false)))
                .thenReturn(turn("trace-3", "OK", null));

        SseEmitter emitter = mock(SseEmitter.class);
        service.stream(new AiChatRequest("报名截止时间", null, null, null, "EDITION_DETAIL"), emitter);

        ArgumentCaptor<Runnable> completion = ArgumentCaptor.forClass(Runnable.class);
        verify(emitter).onCompletion(completion.capture());
        completion.getValue().run();

        verify(executorFuture).cancel(true);
    }

    private AiTurn turn(String traceId, String status, String degradeReason) {
        return new AiTurn(
                traceId, 1001L, "conv-1", 9001L, AiIntent.RULE_QA,
                "第一句回答\n第二句回答", List.of(), Map.of("edition_name", "2026 赛季"),
                null, new GuardStats(0, 0, 2, 0, 0, false, true, List.of(), 0),
                false, degradeReason != null, degradeReason, status, null, "qwen2.5-7b",
                100, 30, 300L, 0L, 500L, "[]", "[]", "v1", List.of()
        );
    }
}

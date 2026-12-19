package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.ai.guard.Citation;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import com.campus.contest.module.ai.tool.AiTeamResolver;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 流式服务：参数/归属校验 → 限流 → 异步编排 → 落库 → 按事件顺序下发。
 *
 * <p>模型非流式输出，校验通过后本服务按句发送 delta（meta / facts / verdict /
 * citation 先于 delta），因此前端不会看到“先出现引用、后被撤回”。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiChatStreamService {

    private static final String ROLE_USER = "USER";
    private static final String ROLE_ASSISTANT = "ASSISTANT";

    private final AiProperties properties;
    private final AiAssistantOrchestrator orchestrator;
    private final AiRateLimiter rateLimiter;
    private final LocalConcurrencyLimiter concurrencyLimiter;
    private final AiMessageMapper messageMapper;
    private final AiCallLogMapper callLogMapper;
    private final TransactionTemplate transactionTemplate;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ExecutorService aiExecutor;
    private final ScheduledExecutorService aiQueueTimeoutScheduler;
    private final EditionService editionService;
    private final AiTeamResolver teamResolver;

    public void stream(AiChatRequest request, SseEmitter emitter) {
        validate(request);
        Long userId = currentUserProvider.requireUserId();
        if (request.editionId() != null) {
            editionService.get(request.editionId());
        }
        if (request.teamId() != null) {
            if (request.editionId() == null) {
                throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "teamId 必须与 editionId 同时提供");
            }
            AiTeamResolver.Resolution resolution = teamResolver.resolve(
                    userId, request.editionId(), request.teamId());
            if (resolution.status() == AiTeamResolver.Status.FORBIDDEN) {
                throw new BizException(
                        ErrorCode.DATA_FORBIDDEN.getCode(),
                        ErrorCode.DATA_FORBIDDEN.getMessage()
                );
            }
            if (resolution.status() != AiTeamResolver.Status.FOUND) {
                throw new BizException(
                        ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                        ErrorCode.RESOURCE_NOT_FOUND.getMessage()
                );
            }
        }
        if (StringUtils.hasText(request.conversationId())) {
            long owned = messageMapper.selectCount(Wrappers.<AiMessageDO>lambdaQuery()
                    .eq(AiMessageDO::getUserId, userId)
                    .eq(AiMessageDO::getConversationId, request.conversationId().trim()));
            if (owned == 0) {
                throw new BizException(
                        ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                        ErrorCode.RESOURCE_NOT_FOUND.getMessage()
                );
            }
        }
        rateLimiter.check(userId);
        String traceId = TraceContext.currentTraceId();
        if (!StringUtils.hasText(traceId)) {
            traceId = TraceContext.startTrace();
        }
        String finalTraceId = traceId;
        long enqueueAt = System.currentTimeMillis();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean started = new AtomicBoolean(false);
        Future<?> future;
        try {
            future = aiExecutor.submit(() -> run(
                    request, userId, finalTraceId, emitter, cancelled, started, enqueueAt));
        } catch (RejectedExecutionException rejected) {
            // 有界队列已满：立即降级，避免请求在队列里无限等待。
            emitQueueFull(request, userId, finalTraceId, emitter, enqueueAt);
            return;
        }
        // 入队后 15 秒仍未获得执行机会，由调度线程直接降级，不再等待任务出队。
        java.util.concurrent.ScheduledFuture<?> queueTimeout = aiQueueTimeoutScheduler.schedule(() -> {
            if (started.compareAndSet(false, true)) {
                cancelled.set(true);
                future.cancel(true);
                emitQueueFull(request, userId, finalTraceId, emitter, enqueueAt);
            }
        }, Math.max(1L, concurrencyLimiter.queueTimeoutMillis()), TimeUnit.MILLISECONDS);
        emitter.onTimeout(() -> {
            cancelled.set(true);
            queueTimeout.cancel(false);
            future.cancel(true);
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
        });
        emitter.onError(error -> {
            cancelled.set(true);
            queueTimeout.cancel(false);
            future.cancel(true);
        });
        emitter.onCompletion(() -> {
            cancelled.set(true);
            queueTimeout.cancel(false);
            future.cancel(true);
        });
    }

    private void run(
            AiChatRequest request,
            Long userId,
            String traceId,
            SseEmitter emitter,
            AtomicBoolean cancelled,
            AtomicBoolean started,
            long enqueueAt
    ) {
        long taskStart = System.currentTimeMillis();
        boolean acquired = false;
        AiTurn turn = null;
        long[] firstByteHolder = {-1L};
        try {
            // 入队超时已由调度线程降级时，任务出队后直接退出。
            if (!started.compareAndSet(false, true) || cancelled.get()) {
                return;
            }
            long budget = concurrencyLimiter.queueTimeoutMillis() - (System.currentTimeMillis() - enqueueAt);
            acquired = concurrencyLimiter.tryAcquire(budget);
            if (cancelled.get()) {
                return;
            }
            turn = orchestrator.answer(request, traceId, !acquired);
            if (!acquired) {
                turn = new AiTurn(
                        turn.traceId(), turn.userId(), turn.conversationId(), turn.messageId(),
                        turn.intent(), turn.answer(), turn.citations(), turn.facts(), turn.verdict(),
                        turn.guard(), turn.refused(), true, "CONCURRENCY_QUEUE_TIMEOUT",
                        "DEGRADED", null, turn.model(), turn.tokensIn(), turn.tokensOut(),
                        turn.modelFirstTokenMs(), turn.firstByteMs(), turn.totalMs(),
                        turn.toolSummaryJson(), turn.retrievalSummaryJson(),
                        turn.promptVersion(), turn.validSegments()
                );
            }
            persistMessages(request, turn);
            if (cancelled.get()) {
                return;
            }
            emit(turn, emitter, taskStart, firstByteHolder);
            // 先发出首个 delta（或 done）并记录真实首字节耗时，再写入调用日志。
            persistCallLog(
                    turn,
                    resolveFirstByteMs(firstByteHolder, taskStart),
                    System.currentTimeMillis() - taskStart
            );
        } catch (Exception exception) {
            if (cancelled.get()) {
                return;
            }
            if (turn != null) {
                try {
                    persistCallLog(
                            turn,
                            resolveFirstByteMs(firstByteHolder, taskStart),
                            System.currentTimeMillis() - taskStart
                    );
                } catch (Exception ignored) {
                    // 日志补偿失败不覆盖原始异常
                }
            }
            log.warn("AI stream failed: {}", exception.getClass().getSimpleName());
            try {
                Map<String, Object> error = new LinkedHashMap<>();
                int code = exception instanceof BizException biz
                        ? biz.getCode()
                        : ErrorCode.INTERNAL_ERROR.getCode();
                error.put("code", code);
                error.put("message", exception instanceof BizException biz
                        ? biz.getMessage()
                        : "AI 助手暂时不可用");
                error.put("retryable", true);
                emitter.send(SseEmitter.event().name("error").data(error));
            } catch (Exception ignored) {
                // 连接可能已断开
            }
        } finally {
            if (acquired) {
                concurrencyLimiter.release();
            }
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
        }
    }

    /**
     * 队列已满或入队超时的立即降级：不进入模型，facts 为空时只提示稍后再试。
     */
    private void emitQueueFull(
            AiChatRequest request,
            Long userId,
            String traceId,
            SseEmitter emitter,
            long enqueueAt
    ) {
        long taskStart = System.currentTimeMillis();
        String conversationId = StringUtils.hasText(request.conversationId())
                ? request.conversationId().trim()
                : UUID.randomUUID().toString();
        AiTurn turn = new AiTurn(
                traceId, userId, conversationId, com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),
                null, "当前提问人数较多，请稍后再试。",
                List.of(), Map.of(), null,
                new GuardStats(0, 0, 0, 0, 0, false, true, List.of(), 0),
                false, true, "CONCURRENCY_QUEUE_FULL", "DEGRADED", null,
                properties.getChatModel(), 0, 0, 0,
                System.currentTimeMillis() - taskStart, System.currentTimeMillis() - taskStart,
                "[]", "{}", properties.getPromptVersion(), List.of()
        );
        long[] firstByteHolder = {-1L};
        try {
            persistMessages(request, turn);
        } catch (Exception exception) {
            log.error("persist rejected AI messages failed", exception);
            try {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("code", ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
                error.put("message", "AI 助手暂时不可用，请稍后重试");
                error.put("retryable", true);
                emitter.send(SseEmitter.event().name("error").data(error));
            } catch (Exception ignored) {
                // 连接可能已断开
            }
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
            return;
        }
        try {
            emit(turn, emitter, taskStart, firstByteHolder);
            persistCallLog(turn, resolveFirstByteMs(firstByteHolder, taskStart),
                    System.currentTimeMillis() - taskStart);
        } catch (Exception exception) {
            log.warn("AI rejected stream failed: {}", exception.getClass().getSimpleName());
        } finally {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
        }
    }

    private long resolveFirstByteMs(long[] firstByteHolder, long taskStart) {
        return firstByteHolder[0] >= 0
                ? firstByteHolder[0]
                : System.currentTimeMillis() - taskStart;
    }

    private void emit(AiTurn turn, SseEmitter emitter, long taskStart, long[] firstByteHolder)
            throws Exception {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("trace_id", turn.traceId());
        meta.put("conversation_id", turn.conversationId());
        // 雪花 ID 超出 JS 安全整数范围，统一以字符串下发，避免反馈接口精度丢失。
        meta.put("message_id", turn.messageId() == null ? null : String.valueOf(turn.messageId()));
        meta.put("model", turn.model());
        meta.put("prompt_version", turn.promptVersion());
        meta.put("intent", turn.intent() == null ? null : turn.intent().name());
        meta.put("answer_mode", "post_validated_stream");
        emitter.send(SseEmitter.event().name("meta").data(meta));

        Map<String, Object> factsEvent = new LinkedHashMap<>();
        factsEvent.put("as_of", turn.verdict() == null
                ? OffsetDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai"))).toString()
                : turn.verdict().asOf());
        factsEvent.put("items", factItems(turn));
        emitter.send(SseEmitter.event().name("facts").data(factsEvent));

        if (turn.verdict() != null) {
            emitter.send(SseEmitter.event().name("verdict").data(turn.verdict()));
        }
        for (Citation citation : turn.citations()) {
            emitter.send(SseEmitter.event().name("citation").data(citation));
        }

        List<String> deltas = deltas(turn.answer());
        for (String delta : deltas) {
            if (firstByteHolder[0] < 0) {
                firstByteHolder[0] = System.currentTimeMillis() - taskStart;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("text", delta);
            emitter.send(SseEmitter.event().name("delta").data(payload));
        }
        if (firstByteHolder[0] < 0) {
            firstByteHolder[0] = System.currentTimeMillis() - taskStart;
        }

        Map<String, Object> done = new LinkedHashMap<>();
        done.put("finish_reason", turn.status());
        done.put("tokens_in", turn.tokensIn());
        done.put("tokens_out", turn.tokensOut());
        done.put("model_first_token_ms", turn.modelFirstTokenMs());
        done.put("first_byte_ms", firstByteHolder[0]);
        done.put("total_ms", System.currentTimeMillis() - taskStart);
        done.put("degraded", turn.degraded());
        done.put("degrade_reason", turn.degradeReason());
        done.put("guard", guardMap(turn.guard()));
        emitter.send(SseEmitter.event().name("done").data(done));
    }

    private List<Map<String, Object>> factItems(AiTurn turn) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (turn.facts() == null) {
            return items;
        }
        String asOf = turn.verdict() == null
                ? OffsetDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai"))).toString()
                : turn.verdict().asOf();
        for (Map.Entry<String, Object> entry : turn.facts().entrySet()) {
            if (entry.getKey().startsWith("tool_error_")) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", entry.getKey());
            item.put("value", entry.getValue());
            item.put("source", "DB");
            item.put("as_of", asOf);
            items.add(item);
        }
        return items;
    }

    private Map<String, Object> guardMap(GuardStats stats) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (stats == null) {
            return map;
        }
        map.put("doc", stats.doc());
        map.put("db", stats.db());
        map.put("transition", stats.transition());
        map.put("dropped", stats.dropped());
        map.put("total_fact_segments", stats.totalFactSegments());
        map.put("refused", stats.refused());
        map.put("eligibility_covered", stats.eligibilityCovered());
        map.put("missing_fact_keys", stats.missingFactKeys());
        map.put("conflict_dropped", stats.conflictDropped());
        return map;
    }

    private List<String> deltas(String answer) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(answer)) {
            return result;
        }
        for (String line : answer.split("\\n")) {
            if (!line.isBlank()) {
                result.add(line.trim());
            }
        }
        return result;
    }

    /**
     * 用户原文落库前脱敏：手机号、邮箱与 8-20 位长数字（学号、证件号）只保留可识别片段。
     */
    static String maskSensitive(String text) {
        if (!StringUtils.hasText(text)) {
            return text;
        }
        return text
                .replaceAll("1[3-9]\\d{9}", "1**********")
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "***@***")
                .replaceAll("\\b\\d{8,20}\\b", "********");
    }

    private void persistMessages(AiChatRequest request, AiTurn turn) {
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            // 用户消息与助手消息必须在同一事务中写入，避免只保存一半。
            transactionTemplate.executeWithoutResult(status -> {
                AiMessageDO userMessage = new AiMessageDO();
                userMessage.setUserId(turn.userId());
                userMessage.setConversationId(turn.conversationId());
                userMessage.setRole(ROLE_USER);
                userMessage.setContent(maskSensitive(request.message().trim()));
                userMessage.setTraceId(turn.traceId());
                userMessage.setCreatedAt(now);
                messageMapper.insert(userMessage);

                AiMessageDO assistantMessage = new AiMessageDO();
                assistantMessage.setId(turn.messageId());
                assistantMessage.setUserId(turn.userId());
                assistantMessage.setConversationId(turn.conversationId());
                assistantMessage.setRole(ROLE_ASSISTANT);
                assistantMessage.setContent(turn.answer());
                assistantMessage.setCitationsJson(writeJson(turn.citations()));
                Map<String, Object> factsPayload = new LinkedHashMap<>();
                factsPayload.put("facts", turn.facts());
                factsPayload.put("verdict", turn.verdict());
                factsPayload.put("guard", guardMap(turn.guard()));
                assistantMessage.setFactsJson(writeJson(factsPayload));
                assistantMessage.setTraceId(turn.traceId());
                assistantMessage.setCreatedAt(now);
                messageMapper.insert(assistantMessage);
            });
        } catch (Exception exception) {
            log.error("persist AI messages failed", exception);
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    "AI 消息保存失败，请稍后重试"
            );
        }
    }

    private void persistCallLog(AiTurn turn, long firstByteMs, long totalMs) {
        try {
            AiCallLogDO callLog = new AiCallLogDO();
            callLog.setTraceId(turn.traceId());
            callLog.setUserId(turn.userId());
            callLog.setConversationId(turn.conversationId());
            callLog.setMessageId(turn.messageId());
            callLog.setIntent(turn.intent() == null ? null : turn.intent().name());
            callLog.setPromptVersion(turn.promptVersion());
            callLog.setModel(turn.model());
            callLog.setTokensIn(turn.tokensIn());
            callLog.setTokensOut(turn.tokensOut());
            callLog.setModelFirstTokenMs(turn.modelFirstTokenMs());
            callLog.setFirstByteMs(firstByteMs);
            callLog.setTotalMs(totalMs);
            callLog.setToolJson(turn.toolSummaryJson());
            callLog.setRetrievalJson(turn.retrievalSummaryJson());
            callLog.setGuardJson(writeJson(guardMap(turn.guard())));
            callLog.setStatus(turn.status());
            callLog.setErrorCode(turn.errorCode());
            callLog.setCreatedAt(LocalDateTime.now(clock));
            callLogMapper.insert(callLog);
        } catch (Exception exception) {
            log.error("persist AI call log failed", exception);
        }
    }

    private void validate(AiChatRequest request) {
        if (request == null || !StringUtils.hasText(request.message())) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "message 不能为空");
        }
        String message = request.message().trim();
        if (message.length() > 2000) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "message 长度不能超过 2000");
        }
        if (StringUtils.hasText(request.conversationId())
                && request.conversationId().trim().length() > 64) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "conversationId 过长");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            return "null";
        }
    }
}

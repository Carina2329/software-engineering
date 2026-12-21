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
 *
 * <p>并发保护分两层：提交到有界线程池时被拒绝立即走“队列已满”降级；已入队但超过
 * queueTimeoutMillis 仍未开始的任务由调度线程取消并同样降级。拿到本地并发令牌后
 * 才调用模型，未拿到令牌时以 skipModel=true 让编排器走确定性降级。用户原文落库前
 * 统一脱敏手机号、邮箱与长数字。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiChatStreamService {

    /** 用户消息角色标识，落库时与助手消息配对。 */
    private static final String ROLE_USER = "USER";
    /** 助手消息角色标识。 */
    private static final String ROLE_ASSISTANT = "ASSISTANT";

    /** AI 开关、模型名与提示词版本等运行配置。 */
    private final AiProperties properties;
    /** 问答编排器，负责检索、工具调用、模型调用与引用校验。 */
    private final AiAssistantOrchestrator orchestrator;
    /** 用户级限流器，在建立 SSE 流之前同步校验。 */
    private final AiRateLimiter rateLimiter;
    /** 本地并发限制器，控制同时在跑的模型调用数并提供队列等待超时配置。 */
    private final LocalConcurrencyLimiter concurrencyLimiter;
    /** AI 消息表 Mapper，用于写入用户/助手消息及校验会话归属。 */
    private final AiMessageMapper messageMapper;
    /** AI 调用日志表 Mapper，用于记录 token、耗时、状态与摘要。 */
    private final AiCallLogMapper callLogMapper;
    /** 事务模板，保证用户消息与助手消息在同一事务内写入。 */
    private final TransactionTemplate transactionTemplate;
    /** 当前登录用户提供者，用于获取 userId。 */
    private final CurrentUserProvider currentUserProvider;
    /** 用于序列化落库的引用与事实 JSON。 */
    private final ObjectMapper objectMapper;
    /** 统一时钟，用于生成消息与调用日志的创建时间。 */
    private final Clock clock;
    /** 执行编排任务的有界线程池，队列满时 submit 抛出 RejectedExecutionException。 */
    private final ExecutorService aiExecutor;
    /** 入队超时调度器，任务超时未开始执行时负责取消并触发降级。 */
    private final ScheduledExecutorService aiQueueTimeoutScheduler;
    /** 届次服务，用于校验请求中的 editionId 真实存在。 */
    private final EditionService editionService;
    /** 队伍归属解析器，校验 teamId 属于当前用户且与 editionId 匹配。 */
    private final AiTeamResolver teamResolver;

    /**
     * 处理一次流式问答请求：同步校验与限流后提交异步任务，立即返回（由 SseEmitter 推送）。
     *
     * <p>校验顺序：请求参数 → 当前用户 → 届次存在性 → 队伍归属（teamId 必须与
     * editionId 同时提供，越权返回 DATA_FORBIDDEN，未找到返回 RESOURCE_NOT_FOUND）→
     * 会话归属（已有 conversationId 必须存在属于当前用户的消息）→ 限流。任一失败直接
     * 抛 BizException，由上层统一异常处理返回普通 JSON，不会建立 SSE 流。</p>
     *
     * <p>提交到有界线程池时若被拒绝，立即走队列已满降级；入队后若超过
     * queueTimeoutMillis 仍未开始执行，由调度线程取消任务并同样走队列降级。
     * 客户端超时、出错或完成都会置取消标记并取消底层任务。</p>
     */
    public void stream(AiChatRequest request, SseEmitter emitter) {
        // 参数、身份与资源归属校验均在建立 SSE 流之前同步完成，失败直接抛业务异常。
        validate(request);
        // 取出当前登录用户 ID，后续会话归属校验与消息落库都要用到。
        Long userId = currentUserProvider.requireUserId();
        // 请求带了届次 ID 时先查一次届次，确认该届次真实存在。
        if (request.editionId() != null) {
            editionService.get(request.editionId());
        }
        // 请求带了队伍 ID 时，必须同时带届次并校验队伍归属。
        if (request.teamId() != null) {
            // 只传 teamId 不传 editionId 无法判断队伍属于哪个届次，直接报参数错误。
            if (request.editionId() == null) {
                throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "teamId 必须与 editionId 同时提供");
            }
            // 解析当前用户在该届次下对这支队伍的访问权限。
            AiTeamResolver.Resolution resolution = teamResolver.resolve(
                    userId, request.editionId(), request.teamId());
            // 队伍存在但不属于当前用户（水平越权）时返回无权限错误。
            if (resolution.status() == AiTeamResolver.Status.FORBIDDEN) {
                throw new BizException(
                        ErrorCode.DATA_FORBIDDEN.getCode(),
                        ErrorCode.DATA_FORBIDDEN.getMessage()
                );
            }
            // 既非无权限又非已找到，说明队伍不存在，返回资源未找到。
            if (resolution.status() != AiTeamResolver.Status.FOUND) {
                throw new BizException(
                        ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                        ErrorCode.RESOURCE_NOT_FOUND.getMessage()
                );
            }
        }
        // 已指定的会话必须至少存在一条属于当前用户的消息，防止越权续写他人会话。
        if (StringUtils.hasText(request.conversationId())) {
            // 按“当前用户 + 会话 ID”统计消息条数，判断这个会话是否属于当前用户。
            long owned = messageMapper.selectCount(Wrappers.<AiMessageDO>lambdaQuery()
                    .eq(AiMessageDO::getUserId, userId)
                    .eq(AiMessageDO::getConversationId, request.conversationId().trim()));
            // 一条消息都没有说明会话不存在或不属于当前用户，返回资源未找到。
            if (owned == 0) {
                throw new BizException(
                        ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                        ErrorCode.RESOURCE_NOT_FOUND.getMessage()
                );
            }
        }
        // 用户级限流同步执行，超限直接返回业务异常（HTTP 429）。
        rateLimiter.check(userId);
        // 取当前请求的链路追踪 ID。
        String traceId = TraceContext.currentTraceId();
        // 上下文里没有 traceId 时新开一个，保证本轮问答的日志与响应都能关联。
        if (!StringUtils.hasText(traceId)) {
            traceId = TraceContext.startTrace();
        }
        // 复制成 effectively final 变量，供下方异步任务与回调闭包捕获。
        String finalTraceId = traceId;
        // 记录请求入队时刻，后面用来计算排队耗时与剩余等待预算。
        long enqueueAt = System.currentTimeMillis();
        // cancelled 标记客户端断开/超时或调度线程已接管降级；started 标记任务是否真正开始执行，
        // 两者配合保证“调度超时降级”与“任务正常执行”最多只有一方生效。
        AtomicBoolean cancelled = new AtomicBoolean(false);
        // started 用 CAS 抢占，保证任务线程和超时调度线程只有一个能真正执行后续逻辑。
        AtomicBoolean started = new AtomicBoolean(false);
        // 保存提交到线程池后返回的 Future，用于超时或客户端断开时取消任务。
        Future<?> future;
        try {
            // 把实际编排任务提交到有界线程池异步执行，本方法立即返回。
            future = aiExecutor.submit(() -> run(
                    request, userId, finalTraceId, emitter, cancelled, started, enqueueAt));
        } catch (RejectedExecutionException rejected) {
            // 有界队列已满：立即降级，避免请求在队列里无限等待。
            emitQueueFull(request, userId, finalTraceId, emitter, enqueueAt);
            // 降级结果已通过 SSE 下发，直接结束本次请求处理。
            return;
        }
        // 入队后 15 秒仍未获得执行机会，由调度线程直接降级，不再等待任务出队。
        java.util.concurrent.ScheduledFuture<?> queueTimeout = aiQueueTimeoutScheduler.schedule(() -> {
            // 用 CAS 尝试把 started 从 false 改成 true；成功说明任务还没真正开始，可以由调度线程接管降级。
            if (started.compareAndSet(false, true)) {
                // 标记已取消，让任务线程即使后续出队也直接退出。
                cancelled.set(true);
                // 尝试中断正在等待或即将执行的线程池任务。
                future.cancel(true);
                // 通过 SSE 下发“队列已满”的降级回答。
                emitQueueFull(request, userId, finalTraceId, emitter, enqueueAt);
            }
        }, Math.max(1L, concurrencyLimiter.queueTimeoutMillis()), TimeUnit.MILLISECONDS);
        // SSE 超时、出错或完成回调统一：置取消标记、撤销超时调度并尝试中断任务线程。
        emitter.onTimeout(() -> {
            // 客户端连接超时，标记任务已取消。
            cancelled.set(true);
            // 取消尚未触发的入队超时调度任务。
            queueTimeout.cancel(false);
            // 取消/中断线程池里对应的编排任务。
            future.cancel(true);
            try {
                // 关闭 SSE 连接释放资源。
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
        });
        // 客户端连接出错时同样取消任务与超时调度。
        emitter.onError(error -> {
            cancelled.set(true);
            queueTimeout.cancel(false);
            future.cancel(true);
        });
        // 客户端连接正常完成时也做同样的清理，防止任务继续占用资源。
        emitter.onCompletion(() -> {
            cancelled.set(true);
            queueTimeout.cancel(false);
            future.cancel(true);
        });
    }

    /**
     * 异步执行单次问答任务。
     *
     * <p>先与调度线程竞争 started 标记，避免已被判超时的任务继续执行；再在剩余队列预算内
     * 尝试获取本地并发令牌，未获取到时不调用模型（skipModel=true），结果标记为
     * CONCURRENCY_QUEUE_TIMEOUT 降级。随后落库用户与助手消息、按序下发 SSE 事件，
     * 最后写入调用日志；finally 中释放并发令牌并结束 emitter。</p>
     *
     * <p>若任务执行期间已取消则静默退出；发生异常时尽量补写调用日志，并向客户端发送
     * error 事件（业务异常透传错误码与消息，其他异常统一为内部错误且标记可重试）。</p>
     */
    private void run(
            AiChatRequest request,
            Long userId,
            String traceId,
            SseEmitter emitter,
            AtomicBoolean cancelled,
            AtomicBoolean started,
            long enqueueAt
    ) {
        // 记录任务真正开始执行的时刻，用于计算首字节耗时与总耗时。
        long taskStart = System.currentTimeMillis();
        // 标记本任务是否成功拿到并发令牌，决定 finally 里是否需要释放。
        boolean acquired = false;
        // 保存编排结果，异常补偿写日志时会用到。
        AiTurn turn = null;
        // 用单元素数组保存首字节耗时；-1 表示尚未发送任何 delta。
        long[] firstByteHolder = {-1L};
        try {
            // 入队超时已由调度线程降级时，任务出队后直接退出。
            if (!started.compareAndSet(false, true) || cancelled.get()) {
                return;
            }
            // 剩余等待预算 = 队列超时阈值 - 已排队耗时；tryAcquire 在预算内等待并发令牌。
            long budget = concurrencyLimiter.queueTimeoutMillis() - (System.currentTimeMillis() - enqueueAt);
            // 在剩余预算内尝试获取本地并发令牌，避免排队太久仍去抢模型资源。
            acquired = concurrencyLimiter.tryAcquire(budget);
            // 等待令牌期间客户端可能已断开，此时不再继续编排。
            if (cancelled.get()) {
                return;
            }
            // 未拿到并发令牌时以 skipModel=true 调用编排器，禁止发起模型请求。
            turn = orchestrator.answer(request, traceId, !acquired);
            // 没拿到并发令牌时，把编排结果改写成“并发队列超时”的降级语义。
            if (!acquired) {
                // 用新的 AiTurn 复制原结果并改写为并发降级语义，保留既有回答、引用与事实。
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
            // 消息落库完成后再检查取消状态，客户端已断开时不再下发事件。
            persistMessages(request, turn);
            // 客户端已断开或任务已取消时，不再发送 SSE 事件。
            if (cancelled.get()) {
                return;
            }
            // 按固定顺序把 meta/facts/verdict/citation/delta/done 事件推送给客户端。
            emit(turn, emitter, taskStart, firstByteHolder);
            // 先发出首个 delta（或 done）并记录真实首字节耗时，再写入调用日志。
            persistCallLog(
                    turn,
                    resolveFirstByteMs(firstByteHolder, taskStart),
                    System.currentTimeMillis() - taskStart
            );
        } catch (Exception exception) {
            // 任务已被取消时视为客户端侧断开，不再补发日志或错误事件。
            if (cancelled.get()) {
                return;
            }
            // 已有编排结果但后续落库/下发失败时，best-effort 补写调用日志以便观测。
            if (turn != null) {
                try {
                    // 用当前已记录的耗时尽量补一条调用日志。
                    persistCallLog(
                            turn,
                            resolveFirstByteMs(firstByteHolder, taskStart),
                            System.currentTimeMillis() - taskStart
                    );
                } catch (Exception ignored) {
                    // 日志补偿失败不覆盖原始异常
                }
            }
            // 只记录异常类型名，避免把敏感信息打进日志。
            log.warn("AI stream failed: {}", exception.getClass().getSimpleName());
            // 通过 SSE error 事件告知前端失败原因；业务异常透传错误码与消息，其余统一为内部错误。
            try {
                // 组装 error 事件的数据体。
                Map<String, Object> error = new LinkedHashMap<>();
                // 业务异常取自身错误码，其他异常统一用内部错误码。
                int code = exception instanceof BizException biz
                        ? biz.getCode()
                        : ErrorCode.INTERNAL_ERROR.getCode();
                error.put("code", code);
                // 业务异常透传自身提示，其他异常用统一的“AI 助手暂时不可用”文案。
                error.put("message", exception instanceof BizException biz
                        ? biz.getMessage()
                        : "AI 助手暂时不可用");
                // 标记该错误可重试，前端可据此给出重试按钮。
                error.put("retryable", true);
                // 向客户端发送名为 error 的 SSE 事件。
                emitter.send(SseEmitter.event().name("error").data(error));
            } catch (Exception ignored) {
                // 连接可能已断开
            }
        } finally {
            // 只有真正获取过并发令牌才释放，避免误减计数。
            if (acquired) {
                concurrencyLimiter.release();
            }
            try {
                // 无论成功失败都结束 SSE 连接，通知客户端流已结束。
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
        // 记录降级任务开始时刻，用于计算耗时字段。
        long taskStart = System.currentTimeMillis();
        // 未携带会话 ID 时生成新会话，与编排器保持一致。
        String conversationId = StringUtils.hasText(request.conversationId())
                ? request.conversationId().trim()
                : UUID.randomUUID().toString();
        // 构造不依赖模型与工具的确定性降级结果：固定文案、空事实、degraded=true。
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
        // 初始化首字节耗时占位数组，后面 emit 时会回填真实值。
        long[] firstByteHolder = {-1L};
        try {
            // 把降级问答的用户消息和助手消息落库，保证对话历史完整。
            persistMessages(request, turn);
        } catch (Exception exception) {
            // 降级消息落库失败时，向前端发送 AI 服务不可用错误并直接结束流。
            log.error("persist rejected AI messages failed", exception);
            try {
                // 组装错误事件数据：统一用 AI 服务不可用错误码。
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("code", ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
                error.put("message", "AI 助手暂时不可用，请稍后重试");
                error.put("retryable", true);
                // 通过 SSE error 事件告知前端失败。
                emitter.send(SseEmitter.event().name("error").data(error));
            } catch (Exception ignored) {
                // 连接可能已断开
            }
            try {
                // 结束 SSE 流。
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
            // 落库失败已处理完毕，直接返回不再下发降级回答。
            return;
        }
        try {
            // 按顺序下发降级回答的 meta/facts/delta/done 等事件。
            emit(turn, emitter, taskStart, firstByteHolder);
            // 写入本次降级调用的观测日志。
            persistCallLog(turn, resolveFirstByteMs(firstByteHolder, taskStart),
                    System.currentTimeMillis() - taskStart);
        } catch (Exception exception) {
            // 下发失败只记录异常类型，不再向客户端抛错（流可能已断）。
            log.warn("AI rejected stream failed: {}", exception.getClass().getSimpleName());
        } finally {
            try {
                // 无论下发成功与否都结束 SSE 流。
                emitter.complete();
            } catch (Exception ignored) {
                // 客户端可能已断开
            }
        }
    }

    /** 返回真实首字节耗时；若尚未记录（如无 delta）则以当前时间相对任务开始的耗时兜底。 */
    private long resolveFirstByteMs(long[] firstByteHolder, long taskStart) {
        // 已记录过首字节耗时就直接用记录值，否则用当前耗时兜底。
        return firstByteHolder[0] >= 0
                ? firstByteHolder[0]
                : System.currentTimeMillis() - taskStart;
    }

    /**
     * 按固定顺序向客户端发送全部 SSE 事件：meta → facts → verdict（可选）→
     * 逐条 citation → 逐条 delta → done。
     *
     * <p>所有事实与引用都先于正文下发，前端不会看到“先引用后撤回”。deltas 按行切分，
     * 首个 delta 发出前记录真实首字节耗时；即使没有 delta 也会在 done 前补记首字节耗时。
     * 雪花 message_id 转字符串避免 JS 精度丢失。</p>
     */
    private void emit(AiTurn turn, SseEmitter emitter, long taskStart, long[] firstByteHolder)
            throws Exception {
        // meta：链路、会话、消息与模型版本等元信息。
        Map<String, Object> meta = new LinkedHashMap<>();
        // 下发链路追踪 ID，方便前端与后端日志关联。
        meta.put("trace_id", turn.traceId());
        // 下发本轮对话的会话 ID，前端后续提问会沿用。
        meta.put("conversation_id", turn.conversationId());
        // 雪花 ID 超出 JS 安全整数范围，统一以字符串下发，避免反馈接口精度丢失。
        meta.put("message_id", turn.messageId() == null ? null : String.valueOf(turn.messageId()));
        // 下发实际使用的模型名。
        meta.put("model", turn.model());
        // 下发提示词版本，便于追溯回答由哪版提示词生成。
        meta.put("prompt_version", turn.promptVersion());
        // 下发意图路由结果（转成字符串名称）；为空时下发 null。
        meta.put("intent", turn.intent() == null ? null : turn.intent().name());
        // 固定标识本次回答采用“先校验后流式”模式。
        meta.put("answer_mode", "post_validated_stream");
        // 发送 meta 事件。
        emitter.send(SseEmitter.event().name("meta").data(meta));

        // facts：as_of 优先取资格结论的基准时间，否则取当前上海时区时间。
        Map<String, Object> factsEvent = new LinkedHashMap<>();
        // 有资格结论时用 verdict 的基准时间，否则取当前上海时区时间作为事实时点。
        factsEvent.put("as_of", turn.verdict() == null
                ? OffsetDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai"))).toString()
                : turn.verdict().asOf());
        // 把本轮 facts 转成条目列表下发。
        factsEvent.put("items", factItems(turn));
        // 发送 facts 事件。
        emitter.send(SseEmitter.event().name("facts").data(factsEvent));

        // verdict 与 citation 必须先于正文 delta 发出，保证前端展示顺序稳定。
        if (turn.verdict() != null) {
            // 有资格结论时单独发一条 verdict 事件。
            emitter.send(SseEmitter.event().name("verdict").data(turn.verdict()));
        }
        // 逐条发送引用事件，前端据此展示引用来源卡片。
        for (Citation citation : turn.citations()) {
            emitter.send(SseEmitter.event().name("citation").data(citation));
        }

        // 正文按行拆分为 delta 逐条下发，首条 delta 发送前记录首字节耗时。
        List<String> deltas = deltas(turn.answer());
        // 逐条发送正文片段。
        for (String delta : deltas) {
            // 第一条 delta 发出前记录首字节耗时（只记一次）。
            if (firstByteHolder[0] < 0) {
                firstByteHolder[0] = System.currentTimeMillis() - taskStart;
            }
            // 组装 delta 事件数据，字段名为 text。
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("text", delta);
            // 发送 delta 事件。
            emitter.send(SseEmitter.event().name("delta").data(payload));
        }
        // 回答为空或全为空白时没有 delta，仍需在 done 前补记首字节耗时。
        if (firstByteHolder[0] < 0) {
            firstByteHolder[0] = System.currentTimeMillis() - taskStart;
        }

        // done：结束原因、token、耗时、降级信息与守卫统计。
        Map<String, Object> done = new LinkedHashMap<>();
        // 下发最终状态作为结束原因（如 OK / REFUSED / DEGRADED）。
        done.put("finish_reason", turn.status());
        // 下发本次调用消耗的输入 token 数。
        done.put("tokens_in", turn.tokensIn());
        // 下发本次调用消耗的输出 token 数。
        done.put("tokens_out", turn.tokensOut());
        // 下发模型首 token 耗时。
        done.put("model_first_token_ms", turn.modelFirstTokenMs());
        // 下发首字节耗时。
        done.put("first_byte_ms", firstByteHolder[0]);
        // 下发从任务开始到现在的总耗时。
        done.put("total_ms", System.currentTimeMillis() - taskStart);
        // 标记本次回答是否走了降级。
        done.put("degraded", turn.degraded());
        // 下发降级原因（未降级时为 null）。
        done.put("degrade_reason", turn.degradeReason());
        // 下发引用守卫的统计信息，便于前端/排查了解校验情况。
        done.put("guard", guardMap(turn.guard()));
        // 发送 done 事件，标志着本次 SSE 流内容结束。
        emitter.send(SseEmitter.event().name("done").data(done));
    }

    /**
     * 将本轮 facts 转为 SSE facts 事件条目。
     *
     * <p>过滤 tool_error_* 键（工具失败细节只进日志/摘要，不作为事实下发展示），
     * 每条附带 source=DB 与统一的 as_of 时间。</p>
     */
    private List<Map<String, Object>> factItems(AiTurn turn) {
        // 准备返回给前端的条目列表。
        List<Map<String, Object>> items = new ArrayList<>();
        // facts 为空时直接返回空列表，避免空指针。
        if (turn.facts() == null) {
            return items;
        }
        // 确定统一的事实时点：有资格结论用其基准时间，否则用当前上海时区时间。
        String asOf = turn.verdict() == null
                ? OffsetDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai"))).toString()
                : turn.verdict().asOf();
        // 遍历本轮 facts 的每个键值对。
        for (Map.Entry<String, Object> entry : turn.facts().entrySet()) {
            // 跳过工具失败信息键，失败细节不向用户展示。
            if (entry.getKey().startsWith("tool_error_")) {
                continue;
            }
            // 为单条事实组装前端可读的条目结构。
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", entry.getKey());
            item.put("value", entry.getValue());
            // 事实来源固定为数据库。
            item.put("source", "DB");
            // 附带统一的事实时点。
            item.put("as_of", asOf);
            items.add(item);
        }
        // 返回组装好的事实条目列表。
        return items;
    }

    /** 将守卫统计转为事件/日志使用的字段映射；null 时返回空 Map。 */
    private Map<String, Object> guardMap(GuardStats stats) {
        // 准备承载统计字段的映射。
        Map<String, Object> map = new LinkedHashMap<>();
        // 统计对象为空时直接返回空映射，避免空指针。
        if (stats == null) {
            return map;
        }
        // DOC 段数量。
        map.put("doc", stats.doc());
        // DB 段数量。
        map.put("db", stats.db());
        // TRANSITION 段数量。
        map.put("transition", stats.transition());
        // 被剔除的段落总数。
        map.put("dropped", stats.dropped());
        // 事实段总数。
        map.put("total_fact_segments", stats.totalFactSegments());
        // 是否整体拒答。
        map.put("refused", stats.refused());
        // 资格结论是否被回答覆盖。
        map.put("eligibility_covered", stats.eligibilityCovered());
        // 资格覆盖校验缺失的事实键列表。
        map.put("missing_fact_keys", stats.missingFactKeys());
        // 因与 verdict 冲突被剔除的段落数。
        map.put("conflict_dropped", stats.conflictDropped());
        // 返回字段映射。
        return map;
    }

    /**
     * 将最终回答按行切分为 delta 片段：丢弃空行并裁剪每行首尾空白，
     * 空回答返回空列表。
     */
    private List<String> deltas(String answer) {
        // 准备承载切分后的正文片段。
        List<String> result = new ArrayList<>();
        // 回答为空或全空白时直接返回空列表。
        if (!StringUtils.hasText(answer)) {
            return result;
        }
        // 按换行符把回答拆成多行，逐行处理。
        for (String line : answer.split("\\n")) {
            // 丢弃空行，其余行去掉首尾空白后作为一条 delta。
            if (!line.isBlank()) {
                result.add(line.trim());
            }
        }
        // 返回切分后的 delta 列表。
        return result;
    }

    /**
     * 用户原文落库前脱敏：手机号、邮箱与 8-20 位长数字（学号、证件号）只保留可识别片段。
     */
    static String maskSensitive(String text) {
        // 文本为空或全空白时无需脱敏，原样返回。
        if (!StringUtils.hasText(text)) {
            return text;
        }
        // 依次把手机号、邮箱和长数字替换成固定掩码，避免敏感信息落库。
        return text
                .replaceAll("1[3-9]\\d{9}", "1**********")
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "***@***")
                .replaceAll("\\b\\d{8,20}\\b", "********");
    }

    /**
     * 在同一事务中写入用户消息与助手消息。
     *
     * <p>用户原文先经 {@link #maskSensitive} 脱敏（手机号、邮箱、长数字）再落库；
     * 助手消息保存回答、引用 JSON 以及包含 facts/verdict/guard 的事实 JSON。
     * 事务失败或写入异常统一转换为 AI 服务不可用错误抛出，避免只保存一半对话。</p>
     */
    private void persistMessages(AiChatRequest request, AiTurn turn) {
        // 取统一时钟的当前时间，作为两条消息的创建时间。
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            // 用户消息与助手消息必须在同一事务中写入，避免只保存一半。
            transactionTemplate.executeWithoutResult(status -> {
                // 构造用户消息记录。
                AiMessageDO userMessage = new AiMessageDO();
                userMessage.setUserId(turn.userId());
                userMessage.setConversationId(turn.conversationId());
                userMessage.setRole(ROLE_USER);
                // 用户原文先裁剪再脱敏，去掉手机号、邮箱和长数字后才落库。
                userMessage.setContent(maskSensitive(request.message().trim()));
                userMessage.setTraceId(turn.traceId());
                userMessage.setCreatedAt(now);
                // 插入用户消息。
                messageMapper.insert(userMessage);

                // 构造助手消息记录，消息 ID 使用本轮预生成的雪花 ID。
                AiMessageDO assistantMessage = new AiMessageDO();
                assistantMessage.setId(turn.messageId());
                assistantMessage.setUserId(turn.userId());
                assistantMessage.setConversationId(turn.conversationId());
                assistantMessage.setRole(ROLE_ASSISTANT);
                // 助手消息正文为最终回答。
                assistantMessage.setContent(turn.answer());
                // 引用列表序列化为 JSON 落库。
                assistantMessage.setCitationsJson(writeJson(turn.citations()));
                // 把 facts、verdict、guard 统计合并成一个事实 JSON 落库。
                Map<String, Object> factsPayload = new LinkedHashMap<>();
                factsPayload.put("facts", turn.facts());
                factsPayload.put("verdict", turn.verdict());
                factsPayload.put("guard", guardMap(turn.guard()));
                assistantMessage.setFactsJson(writeJson(factsPayload));
                assistantMessage.setTraceId(turn.traceId());
                assistantMessage.setCreatedAt(now);
                // 插入助手消息。
                messageMapper.insert(assistantMessage);
            });
        } catch (Exception exception) {
            // 落库失败记录错误日志。
            log.error("persist AI messages failed", exception);
            // 统一转换为 AI 服务不可用业务异常抛给上层。
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    "AI 消息保存失败，请稍后重试"
            );
        }
    }

    /**
     * 写入一次 AI 调用的观测日志（trace、token、耗时、工具/检索摘要、守卫结果、
     * 状态与错误码）。
     *
     * <p>日志写入属于 best-effort：失败只记录 error 日志，不影响已下发给用户的结果。</p>
     */
    private void persistCallLog(AiTurn turn, long firstByteMs, long totalMs) {
        try {
            // 构造调用日志记录。
            AiCallLogDO callLog = new AiCallLogDO();
            callLog.setTraceId(turn.traceId());
            callLog.setUserId(turn.userId());
            callLog.setConversationId(turn.conversationId());
            callLog.setMessageId(turn.messageId());
            // 意图为空时存 null，否则存枚举名称。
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
            // 守卫统计序列化为 JSON 后落库。
            callLog.setGuardJson(writeJson(guardMap(turn.guard())));
            callLog.setStatus(turn.status());
            callLog.setErrorCode(turn.errorCode());
            callLog.setCreatedAt(LocalDateTime.now(clock));
            // 插入调用日志。
            callLogMapper.insert(callLog);
        } catch (Exception exception) {
            // 日志写入失败只记错误日志，不影响已经下发给用户的结果。
            log.error("persist AI call log failed", exception);
        }
    }

    /**
     * 校验请求基础参数：message 非空且不超过 2000 字符，conversationId 可选但不超过 64 字符。
     * 不合法时抛出 INVALID_PARAM。
     */
    private void validate(AiChatRequest request) {
        // 请求体为空或 message 为空/全空白时，直接报参数错误。
        if (request == null || !StringUtils.hasText(request.message())) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "message 不能为空");
        }
        // 去掉首尾空白后检查问题长度上限。
        String message = request.message().trim();
        // 问题超过 2000 字符时拒绝，避免超长输入消耗模型资源。
        if (message.length() > 2000) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "message 长度不能超过 2000");
        }
        // conversationId 可选，但一旦提供就不能超过 64 字符。
        if (StringUtils.hasText(request.conversationId())
                && request.conversationId().trim().length() > 64) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "conversationId 过长");
        }
    }

    /** 序列化落库 JSON 字段，失败时返回字面量 "null"，避免持久化流程因序列化异常中断。 */
    private String writeJson(Object value) {
        try {
            // 正常情况把对象序列化为 JSON 字符串。
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            // 序列化失败时返回字符串 "null"，保证落库字段仍是合法 JSON。
            return "null";
        }
    }
}

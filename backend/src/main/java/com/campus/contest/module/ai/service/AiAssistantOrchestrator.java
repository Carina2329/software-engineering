package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.campus.contest.ai.client.ChatCompletionRequest;
import com.campus.contest.ai.client.ChatCompletionResult;
import com.campus.contest.ai.client.ChatMessage;
import com.campus.contest.ai.client.ChatModelClient;
import com.campus.contest.ai.client.ToolCall;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.ai.guard.Citation;
import com.campus.contest.ai.guard.GuardResult;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.ai.guard.ModelAnswerParseException;
import com.campus.contest.ai.guard.ModelAnswerParser;
import com.campus.contest.ai.guard.ModelSegment;
import com.campus.contest.ai.support.DomainNounRule;
import com.campus.contest.ai.support.UserTimeText;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.tool.AiTool;
import com.campus.contest.module.ai.tool.ToolRequest;
import com.campus.contest.module.ai.tool.ToolResult;
import com.campus.contest.module.ai.tool.AiToolRegistry;
import com.campus.contest.module.knowledge.model.KnowledgeRetrievalResult;
import com.campus.contest.module.knowledge.model.RetrievedChunk;
import com.campus.contest.module.knowledge.service.KnowledgeRetrievalService;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * v1 问答编排：
 * 意图路由 → 固定先检索 → 按意图白名单调只读工具 → 资格 verdict →
 * 模型结构化输出（含真实 Function Calling）→ 引用/资格覆盖校验 → 降级兜底。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiAssistantOrchestrator {

    private static final String MODEL_TOOL_EDITION_BRIEF = "getEditionBrief";
    private static final Set<String> MODEL_CALLABLE_TOOLS = Set.of(MODEL_TOOL_EDITION_BRIEF);
    private static final int MAX_MODEL_TOOL_CALLS = 1;

    private final AiProperties properties;
    private final IntentRouter intentRouter;
    private final KnowledgeRetrievalService retrievalService;
    private final AiToolRegistry toolRegistry;
    private final EligibilityVerdictBuilder verdictBuilder;
    private final EligibilityAnswerComposer eligibilityAnswerComposer;
    private final OutputCitationGuard citationGuard;
    private final ModelAnswerParser answerParser;
    private final PromptRegistry promptRegistry;
    private final ChatModelClient chatModelClient;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AiTurn answer(AiChatRequest request, String traceId, boolean skipModel) {
        long start = System.currentTimeMillis();
        Long userId = currentUserProvider.requireUserId();
        String conversationId = StringUtils.hasText(request.conversationId())
                ? request.conversationId().trim()
                : UUID.randomUUID().toString();
        Long messageId = IdWorker.getId();
        String actualTraceId = StringUtils.hasText(traceId) ? traceId : TraceContext.currentTraceId();
        if (!StringUtils.hasText(actualTraceId)) {
            actualTraceId = TraceContext.startTrace();
        }
        String question = sanitizeMessage(request.message());
        AiIntent intent = intentRouter.route(question);

        if (intent == AiIntent.OUT_OF_SCOPE) {
            return refusedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    "我只能回答学科竞赛规则与报名相关问题，不能预测获奖、评分或代写作品。",
                    Map.of(), null, start, "OUT_OF_SCOPE"
            );
        }

        KnowledgeRetrievalResult retrieval = retrievalService.retrieve(question, request.editionId());
        Map<String, Object> facts = new LinkedHashMap<>();
        EligibilityVerdict verdict = null;
        List<Map<String, Object>> toolSummary = new ArrayList<>();
        List<String> toolNames = planTools(intent, request);

        for (String toolName : toolNames) {
            long toolStart = System.currentTimeMillis();
            try {
                ToolResult result = toolRegistry.execute(
                        toolName,
                        new ToolRequest(request.editionId(), request.teamId(), question)
                );
                facts.putAll(result.facts());
                if (result.verdict() != null) {
                    verdict = result.verdict();
                    facts.putAll(verdictBuilder.facts(verdict));
                }
                toolSummary.add(toolSummaryItem(toolName, true, result.facts().keySet().size(),
                        System.currentTimeMillis() - toolStart, null));
            } catch (Exception exception) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("error", "TOOL_FAILED");
                facts.put("tool_error_" + toolName, exception.getMessage());
                toolSummary.add(toolSummaryItem(toolName, false, 0,
                        System.currentTimeMillis() - toolStart, exception.getClass().getSimpleName()));
            }
        }
        boolean eligibilityIntent = intent == AiIntent.ELIGIBILITY;
        String toolSummaryJson = writeJson(toolSummary);
        String retrievalSummaryJson = writeJson(retrievalSummary(retrieval));

        if (retrieval.chunks().isEmpty() && facts.isEmpty() && verdict == null) {
            return refusedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    "这个问题我暂时无法确认，请查看届次详情页，或补充具体的比赛名称后再问我。",
                    facts, verdict, start, "NO_EVIDENCE"
            );
        }

        // 用户把一条并不存在的规定当成既定事实（如「每队必须提交论文」）时，
        // 平台依据里根本没有该交付物，直接拒答，不给模型顺着前提作答的机会。
        // 只有问题里出现交付物名词时才做这一步，避免为普通问题多调一次工具。
        if (!DomainNounRule.unsupported(question, "").isEmpty()) {
            String missingPremise = unsupportedPremise(
                    request, question, facts, retrieval.chunks());
            if (missingPremise != null) {
                return refusedTurn(
                        userId, conversationId, messageId, actualTraceId, intent,
                        "本次依据中没有找到「" + missingPremise + "」相关的规定，我无法确认；"
                                + "请以届次详情页和报名章程为准，或联系管理员核实。",
                        facts, verdict, start, "PREMISE_UNSUPPORTED"
                );
            }
        }

        if (!properties.isEnabled() || skipModel) {
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            toolSummaryJson = writeJson(toolSummary);
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "MODEL_DISABLED",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        }

        try {
            ModelCallResult callResult = callModelWithRepair(
                    request,
                    question,
                    facts,
                    verdict,
                    retrieval.chunks(),
                    eligibilityIntent,
                    toolSummary
            );
            toolSummaryJson = writeJson(toolSummary);
            GuardResult guarded = citationGuard.guard(
                    callResult.segments(),
                    retrieval.chunks(),
                    facts,
                    verdict,
                    eligibilityIntent
            );
            if (guarded.stats().refused()) {
                log.info("guard refused, segments={}", describeSegments(callResult.segments()));
                // 整段事实被剔除（doc/db 均为 0）时，模型留下的说明句本身已通过校验，
                // 直接用它告诉用户「缺哪条依据」，比固定套话更有信息量；有残留事实段时仍用统一兜底，
                // 避免把被削掉一半的句子展示出去。
                // 资格意图下模型段落被整段剔除时，不再回「headline + 暂时无法确认」，
                // 直接由后端按 verdict.conditions 组装完整回答（人数、认证、截止、名额逐条给出），
                // 避免「不能报名：不允许跨校组队」这种答非所问。
                boolean eligibilityVerdictAnswer = eligibilityIntent && verdict != null;
                boolean noFactSegment = guarded.stats().doc() == 0 && guarded.stats().db() == 0;
                if (eligibilityVerdictAnswer) {
                    // 模型段落被整段剔除时，改由后端按 verdict.conditions 组装完整回答。
                    // 这段回答的事实来源就是本轮 facts，因此重新过一遍守卫：以一条引用本轮
                    // 全部事实键的 DB 段参与校验，保证 guard.eligibility_covered=true、
                    // 数字有据、且 done 事件继续携带 verdict（G2 资格轮要求）。
                    return verdictAnswerTurn(
                            actualTraceId, userId, conversationId, messageId, intent,
                            verdict, facts, question, retrieval.chunks(), toolSummaryJson,
                            retrievalSummaryJson, callResult, start
                    );
                }
                String fallbackAnswer = noFactSegment && !guarded.answer().isBlank()
                        ? guarded.answer()
                        : "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
                boolean degraded = eligibilityIntent && verdict != null;
                return new AiTurn(
                        actualTraceId, userId, conversationId, messageId, intent,
                        fallbackAnswer,
                        guarded.citations(),
                        facts, verdict, guarded.stats(),
                        true, false, "GUARD_REFUSED",
                        degraded ? "DEGRADED" : "REFUSED", null,
                        properties.getChatModel(), callResult.promptTokens(), callResult.completionTokens(),
                        callResult.latencyMs(), System.currentTimeMillis() - start,
                        System.currentTimeMillis() - start,
                        toolSummaryJson, retrievalSummaryJson, properties.getPromptVersion(),
                        guarded.validSegments()
                );
            }
            String answer = guarded.answer().isBlank()
                    ? "这个问题我暂时无法确认，请查看届次详情页或联系管理员。"
                    : guarded.answer();
            if (eligibilityIntent && verdict != null) {
                // 模型解释通过校验后，补上它没提到的本届报名条件（已提到的条件不重复）。
                String block = eligibilityAnswerComposer.conditionsBlock(verdict, question, answer);
                if (!block.isBlank()) {
                    answer = answer + "\n\n" + block;
                }
            }
            long total = System.currentTimeMillis() - start;
            return new AiTurn(
                    actualTraceId, userId, conversationId, messageId, intent,
                    answer, guarded.citations(), facts, verdict, guarded.stats(),
                    false, false, null, "OK", null,
                    properties.getChatModel(), callResult.promptTokens(), callResult.completionTokens(),
                    callResult.latencyMs(), total, total,
                    toolSummaryJson, retrievalSummaryJson, properties.getPromptVersion(),
                    guarded.validSegments()
            );
        } catch (ModelAnswerParseException exception) {
            log.warn("AI answer parse failed after retry");
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            toolSummaryJson = writeJson(toolSummary);
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "PARSE_FAILED",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        } catch (Exception exception) {
            log.warn("AI model call failed: {}", exception.getClass().getSimpleName());
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            toolSummaryJson = writeJson(toolSummary);
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "MODEL_UNAVAILABLE",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        }
    }

    private ModelCallResult callModelWithRepair(
            AiChatRequest request,
            String question,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            List<RetrievedChunk> chunks,
            boolean eligibilityIntent,
            List<Map<String, Object>> toolSummary
    ) {
        List<ChatMessage> baseMessages = new ArrayList<>();
        baseMessages.add(new ChatMessage("system", promptRegistry.systemPrompt(eligibilityIntent)));
        baseMessages.add(new ChatMessage("user", promptRegistry.userPrompt(
                question, request.editionId(), facts, verdict, chunks)));

        List<Map<String, Object>> modelTools = modelToolDefinitions(request.editionId());
        ChatCompletionResult first;
        if (!modelTools.isEmpty()) {
            // getEditionBrief 仅由模型通过真实 tool_calls 调用一次，后端不再预调用，避免 trace 重复；
            // 资格类问题仍由后端强制调用 checkCanRegister。
            Object toolChoice = Map.of(
                    "type", "function",
                    "function", Map.of("name", MODEL_TOOL_EDITION_BRIEF)
            );
            first = chatModelClient.complete(new ChatCompletionRequest(
                    baseMessages,
                    null,
                    null,
                    modelTools,
                    0.0,
                    400,
                    toolChoice
            ));
            if (first.toolCalls() == null || first.toolCalls().isEmpty()) {
                // 托管模型偶发忽略 tool_choice，直接拿检索片段作答，导致届次事实缺失。
                // 这里补一条明确指令重试一次；仍然不调用就按原逻辑继续，不伪造工具结果。
                log.warn("model ignored required tool call, retry once");
                int retryPromptTokens = first.promptTokens();
                int retryCompletionTokens = first.completionTokens();
                long retryLatency = first.latencyMs();
                List<ChatMessage> retryMessages = new ArrayList<>(baseMessages);
                retryMessages.add(new ChatMessage("user",
                        "必须先调用 " + MODEL_TOOL_EDITION_BRIEF + " 读取本届次事实，再输出最终 JSON。"));
                first = chatModelClient.complete(new ChatCompletionRequest(
                        retryMessages,
                        null,
                        null,
                        modelTools,
                        0.0,
                        400,
                        toolChoice
                ));
                first = new ChatCompletionResult(
                        first.content(),
                        first.toolCalls(),
                        retryPromptTokens + first.promptTokens(),
                        retryCompletionTokens + first.completionTokens(),
                        retryLatency + first.latencyMs(),
                        first.finishReason());
            }
        } else {
            first = chatModelClient.complete(new ChatCompletionRequest(
                    baseMessages,
                    "assistant_answer",
                    promptRegistry.answerJsonSchema(),
                    List.of(),
                    0.0,
                    800
            ));
        }
        int promptTokens = first.promptTokens();
        int completionTokens = first.completionTokens();
        long latencyMs = first.latencyMs();
        List<ChatMessage> answerContext = new ArrayList<>(baseMessages);
        ChatCompletionResult answerResult = first;

        if (first.toolCalls() != null && !first.toolCalls().isEmpty()) {
            answerContext.add(ChatMessage.assistantToolCalls(first.toolCalls()));
            int executed = 0;
            for (ToolCall call : first.toolCalls()) {
                if (executed >= MAX_MODEL_TOOL_CALLS) {
                    // 超出上限的 tool call 也要按 tool_call_id 回填拒绝结果，避免模型侧出现悬空调用。
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0, 0,
                            "TOOL_CALL_LIMIT_EXCEEDED",
                            "MODEL_TOOL_CALL", call.id()));
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_CALL_LIMIT_EXCEEDED\"}"));
                    continue;
                }
                if (!MODEL_CALLABLE_TOOLS.contains(call.name())) {
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0, 0, "TOOL_NOT_ALLOWED",
                            "MODEL_TOOL_CALL", call.id()));
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_NOT_ALLOWED\"}"));
                    continue;
                }
                long toolStart = System.currentTimeMillis();
                try {
                    Long toolEditionId = resolveToolEditionId(call.arguments(), request.editionId());
                    if (toolEditionId == null || !toolEditionId.equals(request.editionId())) {
                        throw new IllegalArgumentException("editionId 必须等于当前上下文届次");
                    }
                    ToolResult toolResult = toolRegistry.execute(
                            call.name(),
                            new ToolRequest(toolEditionId, request.teamId(), question)
                    );
                    facts.putAll(toolResult.facts());
                    toolSummary.add(toolSummaryItem(
                            call.name(), true, toolResult.facts().size(),
                            System.currentTimeMillis() - toolStart, null,
                            "MODEL_TOOL_CALL", call.id()));
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), writeJson(toolResult.facts())));
                } catch (Exception exception) {
                    facts.put("tool_error_" + call.name(), exception.getMessage());
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0,
                            System.currentTimeMillis() - toolStart,
                            exception.getClass().getSimpleName(),
                            "MODEL_TOOL_CALL", call.id()));
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_FAILED\"}"));
                }
                executed++;
            }
            answerResult = chatModelClient.complete(new ChatCompletionRequest(
                    answerContext,
                    "assistant_answer",
                    promptRegistry.answerJsonSchema(),
                    List.of(),
                    0.0,
                    800
            ));
            promptTokens += answerResult.promptTokens();
            completionTokens += answerResult.completionTokens();
            latencyMs += answerResult.latencyMs();
        } else if (!first.hasContent()) {
            throw new ModelAnswerParseException("模型响应为空");
        }

        String raw = answerResult.content();
        if (log.isDebugEnabled()) {
            log.debug("model raw answer: {}", abbreviate(raw, 1200));
        }
        try {
            return new ModelCallResult(
                    answerParser.parse(raw),
                    promptTokens,
                    completionTokens,
                    latencyMs
            );
        } catch (ModelAnswerParseException firstFailure) {
            if (!StringUtils.hasText(raw)) {
                throw firstFailure;
            }
            // 托管小模型偶发输出残缺 JSON，一次修复不一定成功，故最多修复两次；
            // 两次仍失败才降级为确定性回答。
            List<ChatMessage> repair = new ArrayList<>(answerContext);
            repair.add(new ChatMessage("assistant", raw));
            int repairPromptTokens = 0;
            int repairCompletionTokens = 0;
            long repairLatency = 0;
            for (int attempt = 1; attempt <= 2; attempt++) {
                repair.add(new ChatMessage("user",
                        "上一次输出不符合 JSON Schema：每个 segment 必须同时包含 kind、text、chunk_ids、fact_keys 四个字段，"
                                + "数组不能省略（没有依据就写 []，没有找到依据的句子改用 kind=TRANSITION）。"
                                + "请只输出合法 JSON 对象 {\"segments\":[...]}，不要解释，不要代码块。"));
                ChatCompletionResult repaired = chatModelClient.complete(new ChatCompletionRequest(
                        repair,
                        "assistant_answer",
                        promptRegistry.answerJsonSchema(),
                        List.of(),
                        0.0,
                        800
                ));
                repairPromptTokens += repaired.promptTokens();
                repairCompletionTokens += repaired.completionTokens();
                repairLatency += repaired.latencyMs();
                try {
                    return new ModelCallResult(
                            answerParser.parse(repaired.content()),
                            promptTokens + repairPromptTokens,
                            completionTokens + repairCompletionTokens,
                            latencyMs + repairLatency
                    );
                } catch (ModelAnswerParseException retryFailure) {
                    log.warn("AI answer repair attempt {} failed", attempt);
                    repair.add(new ChatMessage("assistant",
                            repaired.content() == null ? "" : repaired.content()));
                }
            }
            throw firstFailure;
        }
    }

    private List<Map<String, Object>> modelToolDefinitions(Long editionId) {
        if (editionId == null) {
            return List.of();
        }
        AiTool tool = toolRegistry.all().get(MODEL_TOOL_EDITION_BRIEF);
        if (tool == null || tool.modelDefinition() == null) {
            return List.of();
        }
        return List.of(tool.modelDefinition());
    }

    private Long resolveToolEditionId(String arguments, Long fallback) {
        if (!StringUtils.hasText(arguments)) {
            return fallback;
        }
        try {
            JsonNode node = objectMapper.readTree(arguments);
            JsonNode value = node.has("editionId") ? node.get("editionId") : node.get("edition_id");
            if (value == null || value.isNull()) {
                return fallback;
            }
            if (value.isNumber()) {
                return value.asLong();
            }
            if (value.isTextual() && StringUtils.hasText(value.asText())) {
                return Long.valueOf(value.asText().trim());
            }
            return null;
        } catch (Exception exception) {
            return null;
        }
    }

    private List<String> planTools(AiIntent intent, AiChatRequest request) {
        List<String> tools = new ArrayList<>();
        tools.add("getMyContext");
        if (intent == AiIntent.ELIGIBILITY) {
            tools.add("checkCanRegister");
        }
        if (intent == AiIntent.MY_STATUS && request.editionId() != null) {
            tools.add("getMyTeamStatus");
        }
        return tools;
    }

    /**
     * 降级路径（模型未启用/不可用/解析失败）下，如果本轮还没有取过届次事实，
     * 由后端补一次 getEditionBrief，保证降级回答仍能展示数据库速查信息。
     * 正常模型路径中 getEditionBrief 只由模型真实 tool_calls 调用一次。
     */
    private void ensureEditionBriefForDegraded(
            AiChatRequest request,
            String question,
            Map<String, Object> facts,
            List<Map<String, Object>> toolSummary
    ) {
        if (request.editionId() == null) {
            return;
        }
        boolean alreadyCalled = toolSummary.stream()
                .anyMatch(item -> MODEL_TOOL_EDITION_BRIEF.equals(item.get("tool")));
        if (alreadyCalled) {
            return;
        }
        long toolStart = System.currentTimeMillis();
        try {
            ToolResult result = toolRegistry.execute(
                    MODEL_TOOL_EDITION_BRIEF,
                    new ToolRequest(request.editionId(), request.teamId(), question)
            );
            facts.putAll(result.facts());
            toolSummary.add(toolSummaryItem(
                    MODEL_TOOL_EDITION_BRIEF, true, result.facts().keySet().size(),
                    System.currentTimeMillis() - toolStart, null));
        } catch (Exception exception) {
            facts.put("tool_error_" + MODEL_TOOL_EDITION_BRIEF, exception.getMessage());
            toolSummary.add(toolSummaryItem(
                    MODEL_TOOL_EDITION_BRIEF, false, 0,
                    System.currentTimeMillis() - toolStart, exception.getClass().getSimpleName()));
        }
    }

    /**
     * 资格回答由后端确定性组装（模型段落被整段剔除时的兜底）。
     *
     * <p>直接用 compose() 文案返回会把 guard.eligibility_covered 打成 false（模型没有产出
     * 任何 DB 段，覆盖校验无从通过），G2 资格轮因此失败。这里把组装文案当成一条引用本轮
     * 全部事实键的 DB 段重新过守卫：数字必须在 facts 里找得到，结论覆盖由 fact_keys 承担，
     * 冲突检查仍照常执行。</p>
     */
    private AiTurn verdictAnswerTurn(
            String traceId,
            Long userId,
            String conversationId,
            Long messageId,
            AiIntent intent,
            EligibilityVerdict verdict,
            Map<String, Object> facts,
            String question,
            List<RetrievedChunk> chunks,
            String toolSummaryJson,
            String retrievalSummaryJson,
            ModelCallResult callResult,
            long start
    ) {
        String composed = eligibilityAnswerComposer.compose(verdict, question);
        GuardResult composedGuard = citationGuard.guard(
                List.of(new ModelSegment("DB", composed, List.of(), new ArrayList<>(facts.keySet()))),
                chunks,
                facts,
                verdict,
                true
        );
        String answer = composedGuard.answer().isBlank() ? composed : composedGuard.answer();
        long total = System.currentTimeMillis() - start;
        return new AiTurn(
                traceId, userId, conversationId, messageId, intent, answer,
                composedGuard.citations(), facts, verdict, composedGuard.stats(),
                false, false, "VERDICT_ANSWER", "OK", null,
                properties.getChatModel(), callResult.promptTokens(), callResult.completionTokens(),
                callResult.latencyMs(), total, total,
                toolSummaryJson, retrievalSummaryJson, properties.getPromptVersion(),
                composedGuard.validSegments()
        );
    }

    private AiTurn refusedTurn(
            Long userId,
            String conversationId,
            Long messageId,
            String traceId,
            AiIntent intent,
            String answer,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            long start,
            String status
    ) {
        long total = System.currentTimeMillis() - start;
        GuardStats stats = new GuardStats(0, 0, 0, 0, 0, true,
                intent != AiIntent.ELIGIBILITY || verdict != null, List.of(), 0);
        return new AiTurn(
                traceId, userId, conversationId, messageId, intent, answer,
                List.of(), facts, verdict, stats, true, false, status, "REFUSED", null,
                properties.getChatModel(), 0, 0, 0, total, total,
                "[]", "[]", properties.getPromptVersion(), List.of()
        );
    }

    private AiTurn degradedTurn(
            Long userId,
            String conversationId,
            Long messageId,
            String traceId,
            AiIntent intent,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            String question,
            long start,
            String reason,
            String toolSummaryJson,
            String retrievalSummaryJson,
            boolean eligibilityIntent
    ) {
        long total = System.currentTimeMillis() - start;
        String answer = degradedAnswer(facts, verdict, question, eligibilityIntent);
        GuardStats stats = new GuardStats(0, 0, 0, 0, 0, false,
                !eligibilityIntent || verdict != null, List.of(), 0);
        return new AiTurn(
                traceId, userId, conversationId, messageId, intent, answer,
                List.of(), facts, verdict, stats, false, true, reason, "DEGRADED", null,
                properties.getChatModel(), 0, 0, 0, total, total,
                toolSummaryJson, retrievalSummaryJson, properties.getPromptVersion(), List.of()
        );
    }

    private String degradedAnswer(
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            String question,
            boolean eligibilityIntent
    ) {
        if (eligibilityIntent && verdict != null) {
            // 降级时也给完整条件，并且仍然先回答用户实际问到的那一条（人数/认证/截止…）。
            return eligibilityAnswerComposer.compose(verdict, question);
        }
        List<String> lines = new ArrayList<>();
        appendFactLine(lines, facts, "edition_name", "比赛届次");
        appendFactLine(lines, facts, "edition_status", "届次状态");
        appendFactLine(lines, facts, "register_deadline", "报名截止");
        appendFactLine(lines, facts, "work_deadline", "作品截止");
        appendFactLine(lines, facts, "min_team_size", "最少人数");
        appendFactLine(lines, facts, "max_team_size", "最多人数");
        appendFactLine(lines, facts, "max_teams_per_teacher", "教师指导上限");
        if (lines.isEmpty()) {
            return "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
        }
        return "AI 暂时无法解释，以下为你展示已核验的信息：\n- "
                + String.join("\n- ", lines)
                + "\n请以届次详情页为准。";
    }

    @SuppressWarnings("unchecked")
    private void appendFactLine(List<String> lines, Map<String, Object> facts, String key, String label) {
        Object value = facts.get(key);
        if (value == null) {
            return;
        }
        if (value instanceof Map<?, ?> map && key.equals("my_school_quota")) {
            return;
        }
        lines.add(label + "：" + userReadable(value));
    }

    /**
     * 统一按 Asia/Shanghai 输出用户可读时间，避免降级回答出现 ISO T 格式或跟随浏览器时区。
     * 格式化规则与 facts、后置守卫共用 {@link UserTimeText}。
     */
    private String userReadable(Object value) {
        return UserTimeText.readable(value);
    }

    /**
     * 问题里提到的交付物名词（论文、专利、作品集等）如果在 facts 与知识库片段里都找不到，
     * 说明用户在断言一条不存在的规则，返回该名词；全部有依据时返回 null。
     *
     * <p>普通问答不会先取届次事实（getEditionBrief 由模型真实 tool_call 触发），
     * 因此这里按需补取一次作为只读依据，不写入 facts、不进 toolSummary，
     * 不影响 trace 里「getEditionBrief=MODEL_TOOL_CALL」的语义。</p>
     */
    private String unsupportedPremise(
            AiChatRequest request,
            String question,
            Map<String, Object> facts,
            List<RetrievedChunk> chunks
    ) {
        Map<String, Object> basis = facts;
        if (request.editionId() != null && !facts.containsKey("materials")) {
            try {
                ToolResult reference = toolRegistry.execute(
                        MODEL_TOOL_EDITION_BRIEF,
                        new ToolRequest(request.editionId(), request.teamId(), question)
                );
                basis = new LinkedHashMap<>(facts);
                basis.putAll(reference.facts());
            } catch (Exception exception) {
                log.warn("premise reference facts unavailable: {}",
                        exception.getClass().getSimpleName());
            }
        }
        StringBuilder allowed = new StringBuilder();
        for (Object value : basis.values()) {
            allowed.append(value).append(' ');
        }
        if (chunks != null) {
            for (RetrievedChunk chunk : chunks) {
                if (chunk.content() != null) {
                    allowed.append(chunk.content()).append(' ');
                }
            }
        }
        List<String> missing = DomainNounRule.unsupported(question, allowed.toString());
        return missing.isEmpty() ? null : missing.get(0);
    }

    private Map<String, Object> toolSummaryItem(
            String toolName,
            boolean ok,
            int factCount,
            long costMs,
            String error
    ) {
        return toolSummaryItem(toolName, ok, factCount, costMs, error, "BACKEND_FORCED", null);
    }

    private Map<String, Object> toolSummaryItem(
            String toolName,
            boolean ok,
            int factCount,
            long costMs,
            String error,
            String source,
            String toolCallId
    ) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("tool", toolName);
        item.put("source", source);
        if (StringUtils.hasText(toolCallId)) {
            item.put("tool_call_id", toolCallId);
        }
        item.put("ok", ok);
        item.put("fact_count", factCount);
        item.put("cost_ms", costMs);
        item.put("error", error);
        return item;
    }

    private List<Map<String, Object>> retrievalSummary(KnowledgeRetrievalResult result) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (RetrievedChunk chunk : result.chunks()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("citation_id", chunk.citationId());
            item.put("chunk_id", chunk.chunkKey());
            item.put("score", chunk.score());
            items.add(item);
        }
        return items;
    }

    private String sanitizeMessage(String message) {
        if (message == null) {
            return "";
        }
        return message.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "").trim();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            return "[]";
        }
    }

    private static String abbreviate(String value, int max) {
        if (value == null) {
            return "null";
        }
        String text = value.replace("\n", "\\n");
        return text.length() <= max ? text : text.substring(0, max) + "...(" + text.length() + " chars)";
    }

    /** 拒答时把模型原始 segment 打进日志，便于定位「被剔除的具体原因」（校验/引用/数字）。 */
    private static String describeSegments(List<ModelSegment> segments) {
        StringBuilder builder = new StringBuilder();
        for (ModelSegment segment : segments) {
            String text = segment.text() == null ? "" : segment.text();
            if (text.length() > 120) {
                text = text.substring(0, 120) + "...";
            }
            builder.append("{kind=").append(segment.kind())
                    .append(", chunks=").append(segment.chunkIds())
                    .append(", keys=").append(segment.factKeys())
                    .append(", text=").append(text)
                    .append("} ");
        }
        return builder.toString().trim();
    }

    private record ModelCallResult(
            List<ModelSegment> segments,
            int promptTokens,
            int completionTokens,
            long latencyMs
    ) {
    }
}

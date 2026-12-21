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
 *
 * <p>本类是一次问答的主流程协调者，不直接访问数据库或模型传输细节：所有事实来自
 * {@link KnowledgeRetrievalService} 的检索片段与 {@link AiToolRegistry} 的只读工具，
 * 模型输出必须经 {@link ModelAnswerParser} 解析、{@link OutputCitationGuard} 校验后
 * 才会返回给用户；任何模型调用失败都会降级为确定性回答，不把异常抛给 SSE 层。</p>
 *
 * <p>普通问答不预调 getEditionBrief，仅由模型通过真实 tool_calls 调用一次，避免 trace
 * 重复；资格类问题则由后端强制调用 checkCanRegister，保证 verdict 由平台而非模型给出。
 * 无检索、无事实且无 verdict 时直接拒答，不浪费一次模型调用。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiAssistantOrchestrator {

    /** 仅允许模型通过真实 Function Calling 调用的只读工具名，其余工具只能由后端按意图强制调用。 */
    private static final String MODEL_TOOL_EDITION_BRIEF = "getEditionBrief";
    /** 模型可自主调用的工具白名单；不在白名单内的 tool_call 会被拒绝并回填错误结果。 */
    private static final Set<String> MODEL_CALLABLE_TOOLS = Set.of(MODEL_TOOL_EDITION_BRIEF);
    /** 单轮对话中模型工具调用的最大执行次数，超出的调用只回填 TOOL_CALL_LIMIT_EXCEEDED。 */
    private static final int MAX_MODEL_TOOL_CALLS = 1;

    /** AI 开关、模型名与提示词版本等运行配置；模型禁用时直接走降级路径。 */
    private final AiProperties properties;
    /** 将用户问题路由为 ELIGIBILITY、MY_STATUS、OUT_OF_SCOPE 等意图。 */
    private final IntentRouter intentRouter;
    /** 固定先执行的 RAG 检索服务，提供 DOC 引用片段。 */
    private final KnowledgeRetrievalService retrievalService;
    /** 只读业务工具注册表，按工具名执行并返回 facts 与可选资格 verdict。 */
    private final AiToolRegistry toolRegistry;
    /** 把资格 verdict 展开为可被引用校验识别的 facts 键值。 */
    private final EligibilityVerdictBuilder verdictBuilder;
    /** 资格问题的确定性文案组装器，用于降级和补充未提及的报名条件。 */
    private final EligibilityAnswerComposer eligibilityAnswerComposer;
    /** 结构化引用校验器，负责剔除无据、冲突或格式非法的模型段落。 */
    private final OutputCitationGuard citationGuard;
    /** 模型 JSON 输出解析器，解析失败会触发修复重试与降级。 */
    private final ModelAnswerParser answerParser;
    /** 系统提示词、用户提示词与输出 JSON Schema 的注册表。 */
    private final PromptRegistry promptRegistry;
    /** 托管大模型调用客户端，支持普通补全与 Function Calling。 */
    private final ChatModelClient chatModelClient;
    /** 当前登录用户提供者，用于获取 userId 并绑定消息归属。 */
    private final CurrentUserProvider currentUserProvider;
    /** 用于解析模型 tool_call 参数 JSON 与序列化 trace 摘要。 */
    private final ObjectMapper objectMapper;
    /** 统一时钟依赖；本类当前未直接读取，仅保留为公共注入项。 */
    private final Clock clock;

    /**
     * 执行一轮完整问答编排并返回可下发的结果对象。
     *
     * <p>处理顺序固定为：参数清洗与意图路由 → OUT_OF_SCOPE 直接拒答 →
     * 知识库检索 → 按意图执行后端只读工具并汇总 facts/verdict → 无任何依据时拒答 →
     * 交付物前提校验 → 模型禁用/跳过时降级 → 调用模型（含工具调用与 JSON 修复）→
     * 引用与资格覆盖校验 → 组装最终回答。模型调用阶段的异常统一转为降级结果，
     * 不向外抛出。</p>
     *
     * @param request   前端提交的问题、可选届次与队伍上下文
     * @param traceId   请求链路追踪 ID，为空时回退到当前上下文或新开 trace
     * @param skipModel 为 true 时跳过模型调用（并发限流未取得令牌时由上层传入）
     * @return 包含回答、引用、事实、资格结论与守卫统计的编排结果
     */
    public AiTurn answer(AiChatRequest request, String traceId, boolean skipModel) {
        // 记录本轮问答开始时间，后面用于计算总耗时。
        long start = System.currentTimeMillis();
        // 取当前登录用户 ID，未登录会直接抛认证异常。
        Long userId = currentUserProvider.requireUserId();
        // 请求带会话 ID 就沿用（去首尾空白），否则新生成一个 UUID 作为本轮新会话。
        String conversationId = StringUtils.hasText(request.conversationId())
                ? request.conversationId().trim()
                : UUID.randomUUID().toString();
        // 预生成助手消息的雪花 ID，落库和 SSE meta 都用它。
        Long messageId = IdWorker.getId();
        // 优先用上层传入的 traceId，没有就取当前上下文里的 traceId。
        String actualTraceId = StringUtils.hasText(traceId) ? traceId : TraceContext.currentTraceId();
        // 上下文里也没有 traceId 时新开一个，保证整条链路可追踪。
        if (!StringUtils.hasText(actualTraceId)) {
            actualTraceId = TraceContext.startTrace();
        }
        // 先清洗用户输入并路由意图，后续检索、工具与提示词都以清洗后的问题为准。
        String question = sanitizeMessage(request.message());
        AiIntent intent = intentRouter.route(question);

        // 越界问题（预测获奖、评分、代写等）不检索也不调模型，直接确定性拒答。
        if (intent == AiIntent.OUT_OF_SCOPE) {
            return refusedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    "我只能回答学科竞赛规则与报名相关问题，不能预测获奖、评分或代写作品。",
                    Map.of(), null, start, "OUT_OF_SCOPE"
            );
        }

        // 无论意图如何都先做一次知识库检索，作为 DOC 段唯一来源；后续工具失败不影响已检索片段。
        KnowledgeRetrievalResult retrieval = retrievalService.retrieve(question, request.editionId());
        // facts 保存本轮所有数据库事实；verdict 仅资格意图由 checkCanRegister 产出。
        Map<String, Object> facts = new LinkedHashMap<>();
        EligibilityVerdict verdict = null;
        // 保存后端强制工具的执行摘要，供 trace 与调用日志使用。
        List<Map<String, Object>> toolSummary = new ArrayList<>();
        // 按意图规划本轮后端必须执行的只读工具列表。
        List<String> toolNames = planTools(intent, request);

        // 依次执行后端强制工具；单个工具异常只记录 tool_error_* 与失败摘要，不中断整轮问答。
        for (String toolName : toolNames) {
            // 记录单个工具开始执行的时刻，用于统计耗时。
            long toolStart = System.currentTimeMillis();
            try {
                // 按工具名和当前届次/队伍/问题上下文执行只读工具，拿到返回结果。
                ToolResult result = toolRegistry.execute(
                        toolName,
                        new ToolRequest(request.editionId(), request.teamId(), question)
                );
                // 把工具返回的事实全部并入本轮 facts，供提示词与守卫使用。
                facts.putAll(result.facts());
                // 工具返回 verdict 时，把资格结论展开为 facts 键值供模型引用与守卫校验。
                if (result.verdict() != null) {
                    // 记录资格结论，后续组装回答与统计覆盖情况要用。
                    verdict = result.verdict();
                    // 把 verdict 展开成事实键值并入 facts，让模型和守卫都能引用。
                    facts.putAll(verdictBuilder.facts(verdict));
                }
                // 记录本次工具调用成功的摘要（事实数量与耗时）。
                toolSummary.add(toolSummaryItem(toolName, true, result.facts().keySet().size(),
                        System.currentTimeMillis() - toolStart, null));
            } catch (Exception exception) {
                // 构造工具失败错误对象（当前仅占位，实际失败信息写入下方 facts 与摘要）。
                Map<String, Object> error = new LinkedHashMap<>();
                // 标记错误类型为工具执行失败。
                error.put("error", "TOOL_FAILED");
                // 把异常信息以 tool_error_工具名 为键写入 facts，便于排查。
                facts.put("tool_error_" + toolName, exception.getMessage());
                // 记录本次工具调用失败的摘要（错误类型与耗时）。
                toolSummary.add(toolSummaryItem(toolName, false, 0,
                        System.currentTimeMillis() - toolStart, exception.getClass().getSimpleName()));
            }
        }
        // 标记本轮是否为资格类问题，后续多处分支都依赖它。
        boolean eligibilityIntent = intent == AiIntent.ELIGIBILITY;
        // 工具/检索摘要先序列化为 JSON，后续工具（模型发起或降级补取）更新后需重新序列化。
        String toolSummaryJson = writeJson(toolSummary);
        String retrievalSummaryJson = writeJson(retrievalSummary(retrieval));

        // 检索为空且没有任何工具事实与 verdict 时，没有可依据的信息，直接拒答。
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
            // 检查问题里提到的交付物名词在本轮依据中是否真的存在，返回缺失的名词。
            String missingPremise = unsupportedPremise(
                    request, question, facts, retrieval.chunks());
            // 确实存在无依据的交付物名词时，按“前提不成立”拒答。
            if (missingPremise != null) {
                // 返回说明该规定查无依据的拒答结果。
                return refusedTurn(
                        userId, conversationId, messageId, actualTraceId, intent,
                        "本次依据中没有找到「" + missingPremise + "」相关的规定，我无法确认；"
                                + "请以届次详情页和报名章程为准，或联系管理员核实。",
                        facts, verdict, start, "PREMISE_UNSUPPORTED"
                );
            }
        }

        // 模型被配置禁用或上层要求跳过模型时，不发起任何模型调用，改由后端拼装确定性降级回答；
        // 降级前按需补取一次届次速查事实，保证回答仍能展示数据库速查信息。
        if (!properties.isEnabled() || skipModel) {
            // 降级前按需补取一次届次速查事实，让回答仍能展示数据库信息。
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            // 补取工具可能改动了摘要，这里重新序列化。
            toolSummaryJson = writeJson(toolSummary);
            // 返回模型禁用/跳过场景的确定性降级回答。
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "MODEL_DISABLED",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        }

        try {
            // 模型调用、引用校验都在 try 内完成，解析失败或模型异常分别落到下方降级分支。
            // 调用模型完成结构化回答，内部包含工具调用、第二阶段回答与 JSON 修复。
            ModelCallResult callResult = callModelWithRepair(
                    request,
                    question,
                    facts,
                    verdict,
                    retrieval.chunks(),
                    eligibilityIntent,
                    toolSummary
            );
            // 模型发起的工具调用会追加摘要，这里重新序列化摘要 JSON。
            toolSummaryJson = writeJson(toolSummary);
            // 用引用守卫逐段校验模型输出，剔除无据、冲突或格式非法的段落。
            GuardResult guarded = citationGuard.guard(
                    callResult.segments(),
                    retrieval.chunks(),
                    facts,
                    verdict,
                    eligibilityIntent
            );
            // 守卫判定整体拒答时记录模型原始段落，便于定位被剔除原因。
            if (guarded.stats().refused()) {
                // 记录守卫拒答日志，输出模型原始段落摘要便于排查。
                log.info("guard refused, segments={}", describeSegments(callResult.segments()));
                // 整段事实被剔除（doc/db 均为 0）时，模型留下的说明句本身已通过校验，
                // 直接用它告诉用户「缺哪条依据」，比固定套话更有信息量；有残留事实段时仍用统一兜底，
                // 避免把被削掉一半的句子展示出去。
                // 资格意图下模型段落被整段剔除时，不再回「headline + 暂时无法确认」，
                // 直接由后端按 verdict.conditions 组装完整回答（人数、认证、截止、名额逐条给出），
                // 避免「不能报名：不允许跨校组队」这种答非所问。
                // 资格意图且已有 verdict 时，改用后端按条件组装的完整资格回答。
                boolean eligibilityVerdictAnswer = eligibilityIntent && verdict != null;
                // 判断剔除后是否已经没有任何 DOC/DB 事实段残留。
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
                // 仅当没有任何事实段残留且守卫留下的说明句非空时才复用它，否则使用统一兜底文案。
                String fallbackAnswer = noFactSegment && !guarded.answer().isBlank()
                        ? guarded.answer()
                        : "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
                // 资格意图且已有 verdict 时按降级（DEGRADED）处理，否则记为拒答（REFUSED）。
                boolean degraded = eligibilityIntent && verdict != null;
                // 组装守卫拒答结果：refused=true，状态记 GUARD_REFUSED。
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
            // 守卫通过但正文为空时同样使用统一兜底文案，避免下发空回答。
            String answer = guarded.answer().isBlank()
                    ? "这个问题我暂时无法确认，请查看届次详情页或联系管理员。"
                    : guarded.answer();
            // 资格类问题且已有结论时，补充模型没提到的本届报名条件。
            if (eligibilityIntent && verdict != null) {
                // 模型解释通过校验后，补上它没提到的本届报名条件（已提到的条件不重复）。
                String block = eligibilityAnswerComposer.conditionsBlock(verdict, question, answer);
                // 只有补充条件块非空时才拼接到回答末尾，避免多出空行。
                if (!block.isBlank()) {
                    // 用空行把模型解释和补充条件分隔开。
                    answer = answer + "\n\n" + block;
                }
            }
            // 计算从请求开始到现在的总耗时。
            long total = System.currentTimeMillis() - start;
            // 组装正常通过的回答结果：状态 OK，未拒答未降级。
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
            // 模型输出经修复重试仍无法解析：补取届次速查事实后返回解析失败降级结果。
            // 记录解析失败告警，日志不包含模型原文避免敏感信息。
            log.warn("AI answer parse failed after retry");
            // 补取届次速查事实，保证降级回答仍有可用信息。
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            // 补取工具后重新序列化工具摘要。
            toolSummaryJson = writeJson(toolSummary);
            // 返回 PARSE_FAILED 降级结果。
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "PARSE_FAILED",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        } catch (Exception exception) {
            // 模型调用异常（超时、网络、鉴权等）：统一降级，只记录异常类型避免敏感信息入日志。
            log.warn("AI model call failed: {}", exception.getClass().getSimpleName());
            // 补取届次速查事实，保证降级回答仍有可用信息。
            ensureEditionBriefForDegraded(request, question, facts, toolSummary);
            // 补取工具后重新序列化工具摘要。
            toolSummaryJson = writeJson(toolSummary);
            // 返回 MODEL_UNAVAILABLE 降级结果。
            return degradedTurn(
                    userId, conversationId, messageId, actualTraceId, intent,
                    facts, verdict, question, start, "MODEL_UNAVAILABLE",
                    toolSummaryJson, retrievalSummaryJson, eligibilityIntent
            );
        }
    }

    /**
     * 调用模型生成结构化回答，并在需要时完成工具调用与 JSON 修复。
     *
     * <p>流程分为两阶段：第一阶段在存在届次上下文时向模型暴露 getEditionBrief 并强制
     * tool_choice，模型忽略时追加指令重试一次；随后执行模型发起的 tool_calls（受白名单与
     * 次数限制，每个调用都按 tool_call_id 回填结果），再发起第二阶段请求产出最终 JSON。
     * 无届次上下文时直接以 JSON Schema 约束请求回答。若解析失败，最多追加两轮修复对话；
     * 仍失败则抛出 {@link ModelAnswerParseException} 由上层降级。</p>
     *
     * <p>token 与耗时在多次调用间累加，最终返回总开销。</p>
     *
     * @param request           原始请求，提供 editionId 与 teamId 上下文
     * @param question          清洗后的问题
     * @param facts             本轮已汇总的数据库事实，工具结果会继续并入
     * @param verdict           资格结论，可为 null
     * @param chunks            本轮检索片段，供提示词引用
     * @param eligibilityIntent 是否资格意图，决定系统提示词分支
     * @param toolSummary       工具调用摘要列表，本方法会追加模型发起的工具记录
     * @return 解析后的段落与累计 token、耗时
     */
    private ModelCallResult callModelWithRepair(
            AiChatRequest request,
            String question,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            List<RetrievedChunk> chunks,
            boolean eligibilityIntent,
            List<Map<String, Object>> toolSummary
    ) {
        // 基础对话只含系统规则与用户提示词；后续工具调用与回答阶段都在其副本上追加消息。
        List<ChatMessage> baseMessages = new ArrayList<>();
        // 第一条是系统提示词，按是否资格意图选择规则版本。
        baseMessages.add(new ChatMessage("system", promptRegistry.systemPrompt(eligibilityIntent)));
        // 第二条是用户提示词，包含问题、届次、facts、verdict 与检索片段。
        baseMessages.add(new ChatMessage("user", promptRegistry.userPrompt(
                question, request.editionId(), facts, verdict, chunks)));

        // 仅绑定届次时向模型暴露 getEditionBrief 工具定义，否则直接走 JSON Schema 回答。
        List<Map<String, Object>> modelTools = modelToolDefinitions(request.editionId());
        // 保存第一阶段模型调用结果（可能包含 tool_calls）。
        ChatCompletionResult first;
        if (!modelTools.isEmpty()) {
            // getEditionBrief 仅由模型通过真实 tool_calls 调用一次，后端不再预调用，避免 trace 重复；
            // 资格类问题仍由后端强制调用 checkCanRegister。
            // 强制模型调用 getEditionBrief 工具，确保届次事实被读取。
            Object toolChoice = Map.of(
                    "type", "function",
                    "function", Map.of("name", MODEL_TOOL_EDITION_BRIEF)
            );
            // 发起第一阶段模型请求：要求模型先调用工具，temperature 为 0、限制 400 token。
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
                // 记录模型忽略强制工具调用的告警，准备重试。
                log.warn("model ignored required tool call, retry once");
                // 暂存首轮调用的输入 token，重试后要累加。
                int retryPromptTokens = first.promptTokens();
                // 暂存首轮调用的输出 token。
                int retryCompletionTokens = first.completionTokens();
                // 暂存首轮调用的耗时。
                long retryLatency = first.latencyMs();
                // 复制基础对话，追加一条强制工具调用指令用于重试。
                List<ChatMessage> retryMessages = new ArrayList<>(baseMessages);
                // 明确要求模型必须先调用 getEditionBrief 再输出最终 JSON。
                retryMessages.add(new ChatMessage("user",
                        "必须先调用 " + MODEL_TOOL_EDITION_BRIEF + " 读取本届次事实，再输出最终 JSON。"));
                // 带着强制指令重新发起一次模型请求。
                first = chatModelClient.complete(new ChatCompletionRequest(
                        retryMessages,
                        null,
                        null,
                        modelTools,
                        0.0,
                        400,
                        toolChoice
                ));
                // 重试结果替换首轮结果，同时合并两次调用的 token 与耗时。
                // 把重试结果作为新的首轮结果，同时合并两次调用的 token 与耗时。
                first = new ChatCompletionResult(
                        first.content(),
                        first.toolCalls(),
                        retryPromptTokens + first.promptTokens(),
                        retryCompletionTokens + first.completionTokens(),
                        retryLatency + first.latencyMs(),
                        first.finishReason());
            }
        } else {
            // 未绑定届次时不暴露工具，直接用 JSON Schema 约束模型输出回答。
            first = chatModelClient.complete(new ChatCompletionRequest(
                    baseMessages,
                    "assistant_answer",
                    promptRegistry.answerJsonSchema(),
                    List.of(),
                    0.0,
                    800
            ));
        }
        // 累计 token 与耗时；若进入第二阶段或修复轮次，会继续在此基础累加。
        int promptTokens = first.promptTokens();
        int completionTokens = first.completionTokens();
        long latencyMs = first.latencyMs();
        // 复制基础对话作为第二阶段回答的消息上下文，后续追加工具调用与结果。
        List<ChatMessage> answerContext = new ArrayList<>(baseMessages);
        // 默认第一阶段结果就是最终回答结果，有工具调用时会被第二阶段结果覆盖。
        ChatCompletionResult answerResult = first;

        // 模型发起了工具调用：逐个执行并按 tool_call_id 回填结果，再发起第二阶段回答请求。
        if (first.toolCalls() != null && !first.toolCalls().isEmpty()) {
            // 把模型发起的 tool_calls 作为 assistant 消息加入上下文。
            answerContext.add(ChatMessage.assistantToolCalls(first.toolCalls()));
            // 统计已实际执行的模型工具调用次数，用于上限控制。
            int executed = 0;
            // 逐个处理模型发起的每个工具调用。
            for (ToolCall call : first.toolCalls()) {
                if (executed >= MAX_MODEL_TOOL_CALLS) {
                    // 超出上限的 tool call 也要按 tool_call_id 回填拒绝结果，避免模型侧出现悬空调用。
                    // 超限调用也写入工具摘要并标记为失败。
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0, 0,
                            "TOOL_CALL_LIMIT_EXCEEDED",
                            "MODEL_TOOL_CALL", call.id()));
                    // 按 tool_call_id 回填超限错误结果，避免模型侧出现悬空调用。
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_CALL_LIMIT_EXCEEDED\"}"));
                    // 跳过该调用的实际执行。
                    continue;
                }
                // 工具不在白名单内时拒绝执行，只回填不允许的错误。
                if (!MODEL_CALLABLE_TOOLS.contains(call.name())) {
                    // 记录被拒绝的工具调用摘要。
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0, 0, "TOOL_NOT_ALLOWED",
                            "MODEL_TOOL_CALL", call.id()));
                    // 按 tool_call_id 回填 TOOL_NOT_ALLOWED 错误结果。
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_NOT_ALLOWED\"}"));
                    // 跳过该调用的实际执行。
                    continue;
                }
                // 记录模型工具调用开始时刻，用于统计耗时。
                long toolStart = System.currentTimeMillis();
                try {
                    // 模型传入的 editionId 必须与当前上下文一致，防止越权读取其他届次事实。
                    Long toolEditionId = resolveToolEditionId(call.arguments(), request.editionId());
                    // 解析不出届次或届次与当前上下文不一致，直接拒绝防止越权。
                    if (toolEditionId == null || !toolEditionId.equals(request.editionId())) {
                        // 抛出参数异常，由下方 catch 转成工具失败结果回填模型。
                        throw new IllegalArgumentException("editionId 必须等于当前上下文届次");
                    }
                    // 执行白名单工具，拿到工具返回的事实。
                    ToolResult toolResult = toolRegistry.execute(
                            call.name(),
                            new ToolRequest(toolEditionId, request.teamId(), question)
                    );
                    // 把工具事实并入本轮 facts，供最终回答与守卫使用。
                    facts.putAll(toolResult.facts());
                    // 记录模型发起工具的成功摘要（含 tool_call_id）。
                    toolSummary.add(toolSummaryItem(
                            call.name(), true, toolResult.facts().size(),
                            System.currentTimeMillis() - toolStart, null,
                            "MODEL_TOOL_CALL", call.id()));
                    // 把工具结果序列化为 JSON 按 tool_call_id 回填给模型。
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), writeJson(toolResult.facts())));
                } catch (Exception exception) {
                    // 把失败信息写入 facts 的 tool_error_ 键，便于排查。
                    facts.put("tool_error_" + call.name(), exception.getMessage());
                    // 记录模型发起工具的失败摘要。
                    toolSummary.add(toolSummaryItem(
                            call.name(), false, 0,
                            System.currentTimeMillis() - toolStart,
                            exception.getClass().getSimpleName(),
                            "MODEL_TOOL_CALL", call.id()));
                    // 按 tool_call_id 回填 TOOL_FAILED 错误结果。
                    answerContext.add(ChatMessage.toolResult(
                            call.id(), "{\"error\":\"TOOL_FAILED\"}"));
                }
                // 成功处理完一个调用后，已执行次数加一。
                executed++;
            }
            // 所有 tool_call 都已回填结果（成功或错误），第二阶段请求要求输出最终 JSON。
            answerResult = chatModelClient.complete(new ChatCompletionRequest(
                    answerContext,
                    "assistant_answer",
                    promptRegistry.answerJsonSchema(),
                    List.of(),
                    0.0,
                    800
            ));
            // 累加第二阶段回答的输入 token。
            promptTokens += answerResult.promptTokens();
            // 累加第二阶段回答的输出 token。
            completionTokens += answerResult.completionTokens();
            // 累加第二阶段回答的耗时。
            latencyMs += answerResult.latencyMs();
        } else if (!first.hasContent()) {
            // 既没有工具调用也没有正文，视为空响应直接解析失败。
            // 抛出解析异常，由上层转为解析失败降级。
            throw new ModelAnswerParseException("模型响应为空");
        }

        // 仅调试级别打印截断后的模型原始输出，避免日志过大。
        String raw = answerResult.content();
        if (log.isDebugEnabled()) {
            log.debug("model raw answer: {}", abbreviate(raw, 1200));
        }
        try {
            // 解析成功就返回段落及累计的 token 与耗时。
            return new ModelCallResult(
                    answerParser.parse(raw),
                    promptTokens,
                    completionTokens,
                    latencyMs
            );
        } catch (ModelAnswerParseException firstFailure) {
            // 原始输出为空时没有可修复内容，直接抛出解析异常。
            if (!StringUtils.hasText(raw)) {
                // 抛出首次解析异常，由上层降级。
                throw firstFailure;
            }
            // 托管小模型偶发输出残缺 JSON，一次修复不一定成功，故最多修复两次；
            // 两次仍失败才降级为确定性回答。
            // 复制回答上下文，准备追加非法输出与修复指令。
            List<ChatMessage> repair = new ArrayList<>(answerContext);
            // 把上一次不合法的原始输出作为 assistant 消息放进修复对话。
            repair.add(new ChatMessage("assistant", raw));
            // 累计修复轮次的输入 token。
            int repairPromptTokens = 0;
            // 累计修复轮次的输出 token。
            int repairCompletionTokens = 0;
            // 累计修复轮次的耗时。
            long repairLatency = 0;
            // 最多修复两次，每次失败后把新的非法输出追加进上下文再试。
            for (int attempt = 1; attempt <= 2; attempt++) {
                // 追加一条修复指令，说明 Schema 要求并禁止解释和代码块。
                repair.add(new ChatMessage("user",
                        "上一次输出不符合 JSON Schema：每个 segment 必须同时包含 kind、text、chunk_ids、fact_keys 四个字段，"
                                + "数组不能省略（没有依据就写 []，没有找到依据的句子改用 kind=TRANSITION）。"
                                + "请只输出合法 JSON 对象 {\"segments\":[...]}，不要解释，不要代码块。"));
                // 带着修复对话重新请求模型输出合法 JSON。
                ChatCompletionResult repaired = chatModelClient.complete(new ChatCompletionRequest(
                        repair,
                        "assistant_answer",
                        promptRegistry.answerJsonSchema(),
                        List.of(),
                        0.0,
                        800
                ));
                // 累加本轮修复的输入 token。
                repairPromptTokens += repaired.promptTokens();
                // 累加本轮修复的输出 token。
                repairCompletionTokens += repaired.completionTokens();
                // 累加本轮修复的耗时。
                repairLatency += repaired.latencyMs();
                try {
                    // 修复成功，返回解析结果并合并基础与修复的 token/耗时。
                    return new ModelCallResult(
                            answerParser.parse(repaired.content()),
                            promptTokens + repairPromptTokens,
                            completionTokens + repairCompletionTokens,
                            latencyMs + repairLatency
                    );
                } catch (ModelAnswerParseException retryFailure) {
                    // 记录第几次修复失败。
                    log.warn("AI answer repair attempt {} failed", attempt);
                    // 修复仍失败时把本轮非法输出作为 assistant 消息追加，下一轮继续纠正。
                    // 修复输出为 null 时用空串占位，避免消息内容为空。
                    repair.add(new ChatMessage("assistant",
                            repaired.content() == null ? "" : repaired.content()));
                }
            }
            // 两轮修复均失败，抛出首次解析异常由上层转为 PARSE_FAILED 降级。
            throw firstFailure;
        }
    }

    /**
     * 构造暴露给模型的工具定义列表。
     *
     * <p>仅在绑定届次且注册表提供 getEditionBrief 的模型定义时返回单元素列表；
     * 否则返回空列表，调用方据此决定走带工具强制调用还是直接 JSON Schema 回答。</p>
     */
    private List<Map<String, Object>> modelToolDefinitions(Long editionId) {
        // 未绑定届次时不向模型暴露任何工具。
        if (editionId == null) {
            // 返回空工具列表。
            return List.of();
        }
        // 从工具注册表取出 getEditionBrief 工具实例。
        AiTool tool = toolRegistry.all().get(MODEL_TOOL_EDITION_BRIEF);
        // 工具不存在或没有提供模型定义时同样不暴露工具。
        if (tool == null || tool.modelDefinition() == null) {
            return List.of();
        }
        // 返回只包含 getEditionBrief 定义的模型工具列表。
        return List.of(tool.modelDefinition());
    }

    /**
     * 从模型 tool_call 参数中解析 editionId（兼容 editionId 与 edition_id 两种写法）。
     *
     * <p>参数为空或缺少字段时回退到当前请求届次；参数不是合法 JSON、字段类型不支持
     * 或数字格式非法时返回 null，由调用方按“届次不匹配”拒绝该次调用。</p>
     */
    private Long resolveToolEditionId(String arguments, Long fallback) {
        // 参数为空时直接回退到请求上下文届次。
        if (!StringUtils.hasText(arguments)) {
            return fallback;
        }
        try {
            // 把工具参数解析为 JSON 树。
            JsonNode node = objectMapper.readTree(arguments);
            // 优先取 editionId 字段，兼容下划线写法 edition_id。
            JsonNode value = node.has("editionId") ? node.get("editionId") : node.get("edition_id");
            // 两个字段都没有或值为 null 时回退到请求届次。
            if (value == null || value.isNull()) {
                return fallback;
            }
            // 数字类型直接转成 Long 返回。
            if (value.isNumber()) {
                return value.asLong();
            }
            // 字符串类型且非空白时去掉首尾空白再转 Long。
            if (value.isTextual() && StringUtils.hasText(value.asText())) {
                return Long.valueOf(value.asText().trim());
            }
            // 其他不支持的字段类型返回 null，由调用方拒绝该调用。
            return null;
        } catch (Exception exception) {
            // JSON 非法或数字格式错误时返回 null，按届次不匹配处理。
            return null;
        }
    }

    /**
     * 根据意图规划后端强制执行的只读工具列表。
     *
     * <p>所有意图都会调用 getMyContext 获取当前用户上下文；资格意图追加
     * checkCanRegister 产出 verdict；我的状态意图在绑定届次时追加 getMyTeamStatus。</p>
     */
    private List<String> planTools(AiIntent intent, AiChatRequest request) {
        // 创建本轮要执行的后端工具名列表。
        List<String> tools = new ArrayList<>();
        // 所有意图都先取当前用户上下文，作为基础事实。
        tools.add("getMyContext");
        // 资格类问题强制调用 checkCanRegister，由后端给出资格结论。
        if (intent == AiIntent.ELIGIBILITY) {
            tools.add("checkCanRegister");
        }
        // 我的状态类问题且绑定届次时，追加查询我的队伍状态。
        if (intent == AiIntent.MY_STATUS && request.editionId() != null) {
            tools.add("getMyTeamStatus");
        }
        // 返回规划好的工具列表。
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
        // 未绑定届次时没有可速查的事实，直接跳过。
        if (request.editionId() == null) {
            return;
        }
        // 本轮已调用过 getEditionBrief（例如模型 tool_call 已执行）时不重复调用，避免 trace 重复。
        // 遍历摘要列表，判断本轮是否已经调用过 getEditionBrief。
        boolean alreadyCalled = toolSummary.stream()
                .anyMatch(item -> MODEL_TOOL_EDITION_BRIEF.equals(item.get("tool")));
        // 已调用过就直接返回，不重复调用。
        if (alreadyCalled) {
            return;
        }
        // 记录补取工具开始时刻，用于统计耗时。
        long toolStart = System.currentTimeMillis();
        try {
            // 按当前届次/队伍/问题执行 getEditionBrief 工具。
            ToolResult result = toolRegistry.execute(
                    MODEL_TOOL_EDITION_BRIEF,
                    new ToolRequest(request.editionId(), request.teamId(), question)
            );
            // 把补取到的事实并入 facts。
            facts.putAll(result.facts());
            // 记录本次补取成功的工具摘要。
            toolSummary.add(toolSummaryItem(
                    MODEL_TOOL_EDITION_BRIEF, true, result.facts().keySet().size(),
                    System.currentTimeMillis() - toolStart, null));
        } catch (Exception exception) {
            // 记录工具失败信息。
            facts.put("tool_error_" + MODEL_TOOL_EDITION_BRIEF, exception.getMessage());
            // 记录本次补取失败的工具摘要。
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
        // 由后端按资格结论与条件组装确定性回答文案。
        String composed = eligibilityAnswerComposer.compose(verdict, question);
        // 把组装文案包装成引用本轮全部事实键的 DB 段重新过守卫，确保数字有据、资格覆盖为真。
        // 把组装文案包装成一条引用本轮全部事实键的 DB 段落。
        GuardResult composedGuard = citationGuard.guard(
                List.of(new ModelSegment("DB", composed, List.of(), new ArrayList<>(facts.keySet()))),
                chunks,
                facts,
                verdict,
                true
        );
        // 守卫通过后的文案非空就用它，否则回退到原始组装文案。
        String answer = composedGuard.answer().isBlank() ? composed : composedGuard.answer();
        // 计算从请求开始到现在的总耗时。
        long total = System.currentTimeMillis() - start;
        // 组装资格兜底回答结果：状态 OK、附带 VERDICT_ANSWER 标记。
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

    /**
     * 构造拒答结果（越界、无依据、前提不成立）。
     *
     * <p>不调用模型也不产生引用与摘要；资格意图下 eligibilityCovered 取决于是否已有
     * verdict，其余情况记为已覆盖，避免拒答被误判为资格覆盖失败。</p>
     */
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
        // 计算从请求开始到现在的总耗时。
        long total = System.currentTimeMillis() - start;
        // 拒答不经过模型与守卫：统计计数全部为 0、refused=true；
        // 资格意图下仅当已有 verdict 时记为已覆盖，避免非资格拒答被误判为覆盖失败。
        GuardStats stats = new GuardStats(0, 0, 0, 0, 0, true,
                intent != AiIntent.ELIGIBILITY || verdict != null, List.of(), 0);
        // 组装拒答结果：refused=true、状态 REFUSED、tokens 与耗时清零。
        return new AiTurn(
                traceId, userId, conversationId, messageId, intent, answer,
                List.of(), facts, verdict, stats, true, false, status, "REFUSED", null,
                properties.getChatModel(), 0, 0, 0, total, total,
                "[]", "[]", properties.getPromptVersion(), List.of()
        );
    }

    /**
     * 构造降级结果（模型禁用、不可用或解析失败）。
     *
     * <p>回答由 {@link #degradedAnswer} 确定性拼装，tokens 与模型耗时记为 0；
     * refused=false、degraded=true，状态固定为 DEGRADED 并记录降级原因。</p>
     */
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
        // 计算从请求开始到现在的总耗时。
        long total = System.currentTimeMillis() - start;
        // 由后端确定性拼装降级回答文案。
        String answer = degradedAnswer(facts, verdict, question, eligibilityIntent);
        // 降级回答由后端拼装，未经模型守卫：refused=false；资格意图下仅当有 verdict 时记为已覆盖。
        GuardStats stats = new GuardStats(0, 0, 0, 0, 0, false,
                !eligibilityIntent || verdict != null, List.of(), 0);
        // 组装降级结果：degraded=true、状态 DEGRADED、记录降级原因。
        return new AiTurn(
                traceId, userId, conversationId, messageId, intent, answer,
                List.of(), facts, verdict, stats, false, true, reason, "DEGRADED", null,
                properties.getChatModel(), 0, 0, 0, total, total,
                toolSummaryJson, retrievalSummaryJson, properties.getPromptVersion(), List.of()
        );
    }

    /**
     * 生成降级路径的确定性回答。
     *
     * <p>资格意图且已有 verdict 时由 EligibilityAnswerComposer 逐条组装条件；
     * 否则只罗列 facts 中已核验的关键届次字段，全部缺失时返回统一兜底文案。</p>
     */
    private String degradedAnswer(
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            String question,
            boolean eligibilityIntent
    ) {
        if (eligibilityIntent && verdict != null) {
            // 降级时也给完整条件，并且仍然先回答用户实际问到的那一条（人数/认证/截止…）。
            // 资格类问题由条件组装器逐条给出报名条件。
            return eligibilityAnswerComposer.compose(verdict, question);
        }
        // 按固定顺序挑出对用户最有价值的届次字段，避免暴露整份内部 facts。
        List<String> lines = new ArrayList<>();
        // 追加比赛届次名称。
        appendFactLine(lines, facts, "edition_name", "比赛届次");
        // 追加届次状态。
        appendFactLine(lines, facts, "edition_status", "届次状态");
        // 追加报名截止时间。
        appendFactLine(lines, facts, "register_deadline", "报名截止");
        // 追加作品提交截止时间。
        appendFactLine(lines, facts, "work_deadline", "作品截止");
        // 追加队伍最少人数。
        appendFactLine(lines, facts, "min_team_size", "最少人数");
        // 追加队伍最多人数。
        appendFactLine(lines, facts, "max_team_size", "最多人数");
        // 追加教师指导队伍数量上限。
        appendFactLine(lines, facts, "max_teams_per_teacher", "教师指导上限");
        // 所有关键字段都缺失时返回统一兜底文案。
        if (lines.isEmpty()) {
            return "这个问题我暂时无法确认，请查看届次详情页或联系管理员。";
        }
        // 把已核验字段拼成列表形式的降级回答，并提示以届次详情页为准。
        return "AI 暂时无法解释，以下为你展示已核验的信息：\n- "
                + String.join("\n- ", lines)
                + "\n请以届次详情页为准。";
    }

    /**
     * 从 facts 中读取指定键并追加一行“标签：用户可读值”。
     *
     * <p>键缺失直接跳过；当键为 my_school_quota 且值为 Map 时跳过，避免把内部对象
     * 结构直接拼接展示给用户。</p>
     */
    @SuppressWarnings("unchecked")
    private void appendFactLine(List<String> lines, Map<String, Object> facts, String key, String label) {
        // 按 key 从 facts 中取出对应值。
        Object value = facts.get(key);
        // 键不存在或值为 null 时跳过，不输出该行。
        if (value == null) {
            return;
        }
        // 学校名额是内部对象结构，跳过不直接展示给用户。
        if (value instanceof Map<?, ?> map && key.equals("my_school_quota")) {
            return;
        }
        // 把字段拼成“中文标签：用户可读值”的一行加入列表。
        lines.add(label + "：" + userReadable(value));
    }

    /**
     * 统一按 Asia/Shanghai 输出用户可读时间，避免降级回答出现 ISO T 格式或跟随浏览器时区。
     * 格式化规则与 facts、后置守卫共用 {@link UserTimeText}。
     */
    private String userReadable(Object value) {
        // 委托统一时间文本工具按 Asia/Shanghai 格式化可读值。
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
        // 默认直接用本轮 facts 作为判断依据。
        Map<String, Object> basis = facts;
        // 本轮尚未取过届次速查（facts 无 materials）时按需补取一次作为只读依据，
        // 结果只用于前提校验的 basis，不写回 facts、不进入 toolSummary。
        if (request.editionId() != null && !facts.containsKey("materials")) {
            try {
                // 执行 getEditionBrief 拿到届次事实用于前提校验。
                ToolResult reference = toolRegistry.execute(
                        MODEL_TOOL_EDITION_BRIEF,
                        new ToolRequest(request.editionId(), request.teamId(), question)
                );
                // 复制一份 facts，避免把补取结果写回原始 facts。
                basis = new LinkedHashMap<>(facts);
                // 把补取到的届次事实并入临时依据。
                basis.putAll(reference.facts());
            } catch (Exception exception) {
                // 只记录异常类型名，避免敏感信息入日志。
                log.warn("premise reference facts unavailable: {}",
                        exception.getClass().getSimpleName());
            }
        }
        // 把事实值与检索片段正文拼成“允许出现的依据文本”，交给交付物名词规则判断。
        StringBuilder allowed = new StringBuilder();
        // 把所有事实值拼进依据文本。
        for (Object value : basis.values()) {
            // 每个事实值后加空格分隔，避免相邻值粘连。
            allowed.append(value).append(' ');
        }
        // 有检索片段时把片段正文也拼进依据文本。
        if (chunks != null) {
            // 遍历本轮所有检索片段。
            for (RetrievedChunk chunk : chunks) {
                // 片段正文非空时才拼接。
                if (chunk.content() != null) {
                    // 把片段正文追加到依据文本并加空格分隔。
                    allowed.append(chunk.content()).append(' ');
                }
            }
        }
        // 用交付物名词规则找出问题里提到但依据中找不到的名词。
        List<String> missing = DomainNounRule.unsupported(question, allowed.toString());
        // 没有缺失名词返回 null，有则返回第一个缺失名词。
        return missing.isEmpty() ? null : missing.get(0);
    }

    /** 记录后端强制调用的工具摘要，source 固定为 BACKEND_FORCED 且不带 tool_call_id。 */
    private Map<String, Object> toolSummaryItem(
            String toolName,
            boolean ok,
            int factCount,
            long costMs,
            String error
    ) {
        // 后端强制调用的工具固定来源为 BACKEND_FORCED，且没有 tool_call_id。
        return toolSummaryItem(toolName, ok, factCount, costMs, error, "BACKEND_FORCED", null);
    }

    /**
     * 构造单条工具调用摘要，写入调用日志的 tool 统计。
     *
     * @param source     调用来源：BACKEND_FORCED（后端强制）或 MODEL_TOOL_CALL（模型发起）
     * @param toolCallId 模型发起的 tool_call_id；为空时摘要中不写入该字段
     */
    private Map<String, Object> toolSummaryItem(
            String toolName,
            boolean ok,
            int factCount,
            long costMs,
            String error,
            String source,
            String toolCallId
    ) {
        // 用有序 Map 保存摘要字段，保证序列化顺序稳定。
        Map<String, Object> item = new LinkedHashMap<>();
        // 工具名称。
        item.put("tool", toolName);
        // 调用来源：后端强制或模型发起。
        item.put("source", source);
        // 只有模型发起的调用才带 tool_call_id，后端强制调用不写该字段。
        if (StringUtils.hasText(toolCallId)) {
            item.put("tool_call_id", toolCallId);
        }
        // 本次调用是否成功。
        item.put("ok", ok);
        // 本次调用返回的事实数量。
        item.put("fact_count", factCount);
        // 本次调用耗时（毫秒）。
        item.put("cost_ms", costMs);
        // 失败原因或错误码，成功时为 null。
        item.put("error", error);
        // 返回构造好的摘要条目。
        return item;
    }

    /**
     * 把本轮检索片段压缩为 trace 摘要（citation_id、chunk_id、score），
     * 不包含正文内容，避免日志膨胀或泄露知识库原文。
     */
    private List<Map<String, Object>> retrievalSummary(KnowledgeRetrievalResult result) {
        // 准备保存每条检索片段摘要的列表。
        List<Map<String, Object>> items = new ArrayList<>();
        // 遍历本轮所有检索片段。
        for (RetrievedChunk chunk : result.chunks()) {
            // 单条摘要只保留引用编号、片段键和分数。
            Map<String, Object> item = new LinkedHashMap<>();
            // 记录片段引用编号。
            item.put("citation_id", chunk.citationId());
            // 记录片段在知识库中的唯一键。
            item.put("chunk_id", chunk.chunkKey());
            // 记录检索相关度分数。
            item.put("score", chunk.score());
            // 加入摘要列表。
            items.add(item);
        }
        // 返回全部检索摘要。
        return items;
    }

    /** 清洗用户输入：null 归一为空串，去除除换行/回车/制表符外的控制字符并裁剪首尾空白。 */
    private String sanitizeMessage(String message) {
        // null 输入统一归一为空串。
        if (message == null) {
            return "";
        }
        // 去掉除换行/回车/制表符外的控制字符，并裁剪首尾空白。
        return message.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "").trim();
    }

    /** 序列化 trace 摘要为 JSON，失败时返回空数组字符串 "[]" 保证字段始终可解析。 */
    private String writeJson(Object value) {
        try {
            // 正常序列化为 JSON 字符串。
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            // 序列化失败时返回空数组字符串 "[]"，保证 trace 字段始终可解析。
            return "[]";
        }
    }

    /** 将调试日志中的长文本截断到指定长度，并把换行转义为字面量 \n 以保持单行日志。 */
    private static String abbreviate(String value, int max) {
        // null 值直接返回字符串 "null"，方便日志识别。
        if (value == null) {
            return "null";
        }
        // 把换行符转义成字面量 \n，保持日志单行。
        String text = value.replace("\n", "\\n");
        // 未超过上限原样返回，超过则截断并附上原长度。
        return text.length() <= max ? text : text.substring(0, max) + "...(" + text.length() + " chars)";
    }

    /** 拒答时把模型原始 segment 打进日志，便于定位「被剔除的具体原因」（校验/引用/数字）。 */
    private static String describeSegments(List<ModelSegment> segments) {
        // 用 StringBuilder 拼接所有段落的可读描述。
        StringBuilder builder = new StringBuilder();
        // 逐个段落输出类型、引用编号、事实键和正文摘要。
        for (ModelSegment segment : segments) {
            // 正文为 null 时用空串代替。
            String text = segment.text() == null ? "" : segment.text();
            // 正文超过 120 字符时截断，避免日志过长。
            if (text.length() > 120) {
                text = text.substring(0, 120) + "...";
            }
            // 拼出该段落的 kind、chunks、keys 与截断后的正文。
            builder.append("{kind=").append(segment.kind())
                    .append(", chunks=").append(segment.chunkIds())
                    .append(", keys=").append(segment.factKeys())
                    .append(", text=").append(text)
                    .append("} ");
        }
        // 去掉末尾多余空格后返回完整描述。
        return builder.toString().trim();
    }

    /** 单轮模型调用的解析结果与累计开销，供上层守卫与 trace 记录使用。 */
    private record ModelCallResult(
            List<ModelSegment> segments,
            int promptTokens,
            int completionTokens,
            long latencyMs
    ) {
    }
}

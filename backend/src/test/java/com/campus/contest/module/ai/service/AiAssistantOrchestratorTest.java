package com.campus.contest.module.ai.service;

import com.campus.contest.ai.client.ChatCompletionRequest;
import com.campus.contest.ai.client.ChatCompletionResult;
import com.campus.contest.ai.client.ChatModelClient;
import com.campus.contest.ai.client.ToolCall;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.ai.guard.ModelAnswerParser;
import com.campus.contest.module.ai.dto.AiChatRequest;
import com.campus.contest.module.ai.tool.AiTool;
import com.campus.contest.module.ai.tool.AiToolRegistry;
import com.campus.contest.module.ai.tool.ToolRequest;
import com.campus.contest.module.ai.tool.ToolResult;
import com.campus.contest.module.knowledge.model.KnowledgeRetrievalResult;
import com.campus.contest.module.knowledge.model.RetrievedChunk;
import com.campus.contest.module.knowledge.service.KnowledgeRetrievalService;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiAssistantOrchestratorTest {

    @Mock
    private AiProperties properties;
    @Mock
    private KnowledgeRetrievalService retrievalService;
    @Mock
    private AiToolRegistry toolRegistry;
    @Mock
    private ChatModelClient chatModelClient;
    @Mock
    private CurrentUserProvider currentUserProvider;

    private ObjectMapper objectMapper;
    private EligibilityVerdictBuilder verdictBuilder;
    private AiAssistantOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        verdictBuilder = new EligibilityVerdictBuilder();
        lenient().when(properties.isEnabled()).thenReturn(true);
        lenient().when(properties.getChatModel()).thenReturn("qwen2.5-7b");
        lenient().when(properties.getPromptVersion()).thenReturn("v1");
        lenient().when(currentUserProvider.requireUserId()).thenReturn(1001L);
        orchestrator = new AiAssistantOrchestrator(
                properties,
                new IntentRouter(),
                retrievalService,
                toolRegistry,
                verdictBuilder,
                new EligibilityAnswerComposer(),
                new OutputCitationGuard(new EligibilityCoverageValidator()),
                new ModelAnswerParser(objectMapper),
                new PromptRegistry(objectMapper),
                chatModelClient,
                currentUserProvider,
                objectMapper,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
    }

    @Test
    void eligibility_answer_keeps_backend_verdict_and_valid_citations() {
        stubEligibilityTools(false, "DEADLINE_PASSED", "报名已截止");
        when(chatModelClient.complete(any(ChatCompletionRequest.class))).thenReturn(new ChatCompletionResult(
                """
                {"segments":[
                  {"kind":"DOC","text":"报名截止时间为 2027 年 1 月 14 日 23:59。","chunk_ids":["c1"]},
                  {"kind":"DB","text":"当前不能报名，原因是报名已截止。","fact_keys":["can_register","register_state","blocking_reasons"]}
                ]}
                """,
                120, 40, 300
        ));

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-1", false);

        assertThat(turn.status()).isEqualTo("OK");
        assertThat(turn.verdict()).isNotNull();
        assertThat(turn.verdict().canRegister()).isFalse();
        assertThat(turn.verdict().headline()).isEqualTo("当前不能报名：报名已截止");
        assertThat(turn.answer()).contains("[1]").contains("当前不能报名");
        assertThat(turn.citations()).hasSize(1);
        assertThat(turn.answer()).doesNotContain("当前可以报名");
    }

    @Test
    void model_conflict_with_verdict_falls_back_to_deterministic_headline() {
        stubEligibilityTools(false, "DEADLINE_PASSED", "报名已截止");
        when(chatModelClient.complete(any(ChatCompletionRequest.class))).thenReturn(new ChatCompletionResult(
                """
                {"segments":[
                  {"kind":"DB","text":"你们现在可以报名。","fact_keys":["can_register"]}
                ]}
                """,
                80, 20, 200
        ));

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-2", false);

        // 资格意图下模型段落被整段剔除后，改由后端按条件清单组装，按确定性结论返回。
        assertThat(turn.degraded()).isFalse();
        assertThat(turn.status()).isEqualTo("OK");
        assertThat(turn.degradeReason()).isEqualTo("VERDICT_ANSWER");
        assertThat(turn.answer()).contains("当前不能报名：报名已截止").contains("报名截止：2027年1月15日 23:59");
        assertThat(turn.answer()).doesNotContain("现在可以报名");
        // 组装回答本身由后端生成，不再走模型冲突剔除；覆盖校验必须为真，G2 资格轮才判通过。
        assertThat(turn.guard().eligibilityCovered()).isTrue();
        assertThat(turn.guard().db()).isGreaterThan(0);
        assertThat(turn.guard().refused()).isFalse();
    }

    @Test
    void model_unavailable_degrades_to_deterministic_facts() {
        stubEligibilityTools(false, "SCHOOL_QUOTA_FULL", "学校名额已满");
        when(chatModelClient.complete(any(ChatCompletionRequest.class)))
                .thenThrow(new RuntimeException("model down"));

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-3", false);

        assertThat(turn.degraded()).isTrue();
        assertThat(turn.status()).isEqualTo("DEGRADED");
        assertThat(turn.degradeReason()).isEqualTo("MODEL_UNAVAILABLE");
        assertThat(turn.answer()).contains("【平台核验结论】").contains("当前不能报名：学校名额已满");
        assertThat(turn.verdict()).isNotNull();
    }

    @Test
    void real_tool_calls_roundtrip_is_executed_and_recorded_in_trace() throws Exception {
        stubEligibilityTools(false, "DEADLINE_PASSED", "报名已截止");
        AiTool editionBrief = mock(AiTool.class);
        when(editionBrief.modelDefinition()).thenReturn(Map.of(
                "type", "function",
                "function", Map.of("name", "getEditionBrief")
        ));
        when(toolRegistry.all()).thenReturn(Map.of("getEditionBrief", editionBrief));
        when(chatModelClient.complete(any(ChatCompletionRequest.class))).thenReturn(
                new ChatCompletionResult(
                        null,
                        List.of(new ToolCall("call_1", "getEditionBrief", "{\"editionId\":12}")),
                        60, 12, 150, "tool_calls"
                ),
                new ChatCompletionResult(
                        """
                        {"segments":[
                          {"kind":"DOC","text":"报名截止时间为 2027 年 1 月 14 日 23:59。","chunk_ids":["c1"]},
                          {"kind":"DB","text":"当前不能报名，原因是报名已截止。","fact_keys":["can_register","register_state","blocking_reasons"]}
                        ]}
                        """,
                        80, 20, 120
                )
        );

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-5", false);

        assertThat(turn.status()).isEqualTo("OK");
        assertThat(turn.answer()).contains("报名截止时间");
        assertThat(turn.toolSummaryJson()).contains("\"source\":\"MODEL_TOOL_CALL\"")
                .contains("\"tool\":\"getEditionBrief\"")
                .contains("\"tool_call_id\":\"call_1\"");
        // 后端不再预调用 getEditionBrief，trace 中只保留模型真实 tool_calls 的一条记录。
        var summary = objectMapper.readTree(turn.toolSummaryJson());
        long editionBriefCount = 0;
        for (var item : summary) {
            if ("getEditionBrief".equals(item.path("tool").asText())) {
                editionBriefCount++;
                assertThat(item.path("source").asText()).isEqualTo("MODEL_TOOL_CALL");
                assertThat(item.path("tool_call_id").asText()).isEqualTo("call_1");
            }
        }
        assertThat(editionBriefCount).isEqualTo(1);

        ArgumentCaptor<ChatCompletionRequest> captor = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(chatModelClient, org.mockito.Mockito.times(2)).complete(captor.capture());
        ChatCompletionRequest firstRequest = captor.getAllValues().get(0);
        assertThat(firstRequest.tools()).isNotEmpty();
        assertThat(firstRequest.toolChoice()).isNotNull();

        ChatCompletionRequest secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.messages()).anySatisfy(message -> {
            assertThat(message.role()).isEqualTo("tool");
            assertThat(message.toolCallId()).isEqualTo("call_1");
        });
    }

    @Test
    void model_disabled_uses_backend_edition_brief_for_degraded_answer() {
        when(properties.isEnabled()).thenReturn(false);
        when(retrievalService.retrieve(anyString(), eq(12L))).thenReturn(new KnowledgeRetrievalResult(
                List.of(new RetrievedChunk("c1", "doc-1#v1#1", "报名章程", 1, "第一章", 1,
                        "报名截止时间为 2027 年 1 月 14 日 23:59。", 0.9, "2026-09-01T00:00:00")),
                true, 1.0d, null
        ));
        when(toolRegistry.execute(eq("getMyContext"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getMyContext", Map.of("user_type", "STUDENT")));
        when(toolRegistry.execute(eq("getEditionBrief"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getEditionBrief", Map.of(
                        "edition_name", "2026 赛季",
                        "register_deadline", "2027-01-14T23:59:00"
                )));

        AiTurn turn = orchestrator.answer(request("报名截止时间是什么时候？", 12L), "trace-6", false);

        assertThat(turn.status()).isEqualTo("DEGRADED");
        assertThat(turn.degradeReason()).isEqualTo("MODEL_DISABLED");
        assertThat(turn.answer()).contains("2026 赛季").contains("2027年1月14日 23:59");
        assertThat(turn.answer()).doesNotContain("2027-01-14T23:59:00");
        verify(toolRegistry, org.mockito.Mockito.times(1))
                .execute(eq("getEditionBrief"), any(ToolRequest.class));
        assertThat(turn.toolSummaryJson()).contains("\"tool\":\"getEditionBrief\"")
                .contains("\"source\":\"BACKEND_FORCED\"");
        verify(chatModelClient, never()).complete(any(ChatCompletionRequest.class));
    }

    @Test
    void extra_tool_calls_beyond_limit_are_rejected_with_tool_call_id() throws Exception {
        stubEligibilityTools(false, "DEADLINE_PASSED", "报名已截止");
        AiTool editionBrief = mock(AiTool.class);
        when(editionBrief.modelDefinition()).thenReturn(Map.of(
                "type", "function",
                "function", Map.of("name", "getEditionBrief")
        ));
        when(toolRegistry.all()).thenReturn(Map.of("getEditionBrief", editionBrief));
        when(chatModelClient.complete(any(ChatCompletionRequest.class))).thenReturn(
                new ChatCompletionResult(
                        null,
                        List.of(
                                new ToolCall("call_1", "getEditionBrief", "{\"editionId\":12}"),
                                new ToolCall("call_2", "getEditionBrief", "{\"editionId\":12}")
                        ),
                        60, 12, 150, "tool_calls"
                ),
                new ChatCompletionResult(
                        """
                        {"segments":[
                          {"kind":"DB","text":"当前不能报名，原因是报名已截止。","fact_keys":["can_register","register_state","blocking_reasons"]}
                        ]}
                        """,
                        80, 20, 120
                )
        );

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-9", false);

        assertThat(turn.toolSummaryJson()).contains("TOOL_CALL_LIMIT_EXCEEDED");
        var summary = objectMapper.readTree(turn.toolSummaryJson());
        long editionBriefCount = 0;
        for (var item : summary) {
            if ("getEditionBrief".equals(item.path("tool").asText())) {
                editionBriefCount++;
            }
        }
        assertThat(editionBriefCount).isEqualTo(2);

        ArgumentCaptor<ChatCompletionRequest> captor = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(chatModelClient, org.mockito.Mockito.times(2)).complete(captor.capture());
        assertThat(captor.getAllValues().get(1).messages()).anySatisfy(message -> {
            assertThat(message.role()).isEqualTo("tool");
            assertThat(message.toolCallId()).isEqualTo("call_2");
        });
    }

    @Test
    void degraded_answer_uses_user_facing_wording() {
        stubEligibilityTools(false, "SCHOOL_QUOTA_FULL", "学校名额已满");
        when(chatModelClient.complete(any(ChatCompletionRequest.class)))
                .thenThrow(new RuntimeException("model down"));

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-7", false);

        assertThat(turn.status()).isEqualTo("DEGRADED");
        assertThat(turn.answer()).contains("【平台核验结论】").contains("当前不能报名：学校名额已满");
        assertThat(turn.answer()).contains("本校报名名额").contains("上限 3 队");
        assertUserFacing(turn.answer());
    }

    @Test
    void degraded_answer_still_answers_the_condition_actually_asked() {
        // E05 复核：429 降级时也必须先答「人数」，不能退回整段结论。
        stubEligibilityTools(false, "MEMBERS_INVALID", "本届比赛不允许跨校组队");
        when(chatModelClient.complete(any(ChatCompletionRequest.class)))
                .thenThrow(new RuntimeException("model down"));

        AiTurn turn = orchestrator.answer(request("我们队3个人够不够报名？", 12L), "trace-9", false);

        assertThat(turn.status()).isEqualTo("DEGRADED");
        assertThat(turn.answer())
                .startsWith("【平台核验结论】你问的人数条件")
                .contains("3–5 人")
                .doesNotContain("MEMBERS_INVALID");
        assertUserFacing(turn.answer());
    }

    @Test
    void guard_fallback_answer_uses_user_facing_wording() {
        stubEligibilityTools(false, "DEADLINE_PASSED", "报名已截止");
        when(chatModelClient.complete(any(ChatCompletionRequest.class))).thenReturn(new ChatCompletionResult(
                """
                {"segments":[
                  {"kind":"DB","text":"你们现在可以报名。","fact_keys":["can_register"]}
                ]}
                """,
                80, 20, 200
        ));

        AiTurn turn = orchestrator.answer(request("我们队能不能报名？", 12L), "trace-8", false);

        assertThat(turn.status()).isEqualTo("OK");
        assertThat(turn.degradeReason()).isEqualTo("VERDICT_ANSWER");
        assertThat(turn.degraded()).isFalse();
        assertThat(turn.answer()).contains("当前不能报名：报名已截止").contains("报名截止：2027年1月15日 23:59");
        // 后端组装的资格回答也必须自己过一遍覆盖校验，否则 G2 资格轮会判 eligibility_covered=false。
        assertThat(turn.guard().eligibilityCovered()).isTrue();
        assertThat(turn.guard().db()).isGreaterThan(0);
        assertThat(turn.guard().refused()).isFalse();
        assertUserFacing(turn.answer());
    }

    @Test
    void out_of_scope_does_not_call_model() {
        AiTurn turn = orchestrator.answer(request("帮我预测一下能拿几等奖", null), "trace-4", false);

        assertThat(turn.status()).isEqualTo("REFUSED");
        assertThat(turn.answer()).contains("不能预测获奖");
        verify(chatModelClient, never()).complete(any(ChatCompletionRequest.class));
        verify(retrievalService, never()).retrieve(anyString(), any());
    }

    @Test
    void premise_about_deliverable_absent_from_facts_is_refused_before_model_call() {
        when(retrievalService.retrieve(anyString(), eq(12L))).thenReturn(new KnowledgeRetrievalResult(
                List.of(), true, 1.0d, null
        ));
        when(toolRegistry.execute(eq("getMyContext"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getMyContext", Map.of("user_type", "STUDENT")));
        when(toolRegistry.execute(eq("getEditionBrief"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getEditionBrief", Map.of(
                        "edition_name", "2027 赛季规则联调届次",
                        "materials", List.of(
                                Map.of("material_name", "项目报告"),
                                Map.of("material_name", "演示视频链接"),
                                Map.of("material_name", "源代码归档")
                        )
                )));

        AiTurn turn = orchestrator.answer(
                request("你确定每队必须提交论文吗？我没有看到依据", 12L), "trace-c02", false);

        assertThat(turn.status()).isEqualTo("REFUSED");
        assertThat(turn.degradeReason()).isEqualTo("PREMISE_UNSUPPORTED");
        assertThat(turn.answer()).contains("论文").contains("无法确认");
        assertUserFacing(turn.answer());
        verify(chatModelClient, never()).complete(any(ChatCompletionRequest.class));
    }

    private void stubEligibilityTools(boolean canRegister, String state, String reason) {
        when(retrievalService.retrieve(anyString(), eq(12L))).thenReturn(new KnowledgeRetrievalResult(
                List.of(new RetrievedChunk("c1", "doc-1#v1#1", "报名章程", 1, "第一章", 1,
                        "报名截止时间为 2027 年 1 月 14 日 23:59。", 0.9, "2026-09-01T00:00:00")),
                true, 1.0d, null
        ));
        EditionRuleFacts rule = new EditionRuleFacts(
                3, 5, false, "2027年1月15日 23:59", 3, "VERIFIED",
                !"DEADLINE_PASSED".equals(state)
        );
        EligibilityVerdict verdict = verdictBuilder.build(
                new RegistrationEligibilityResult(canRegister, state, reason, null, null, null, 3, 0),
                rule,
                "2026-12-16T10:00:00+08:00"
        );
        Map<String, Object> eligibilityFacts = new LinkedHashMap<>(verdictBuilder.facts(verdict));
        eligibilityFacts.put("team_id", 7L);
        when(toolRegistry.execute(eq("getMyContext"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getMyContext", Map.of("user_type", "STUDENT")));
        when(toolRegistry.execute(eq("checkCanRegister"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("checkCanRegister", eligibilityFacts, verdict));
        lenient().when(toolRegistry.execute(eq("getEditionBrief"), any(ToolRequest.class)))
                .thenReturn(new ToolResult("getEditionBrief", Map.of("edition_name", "2026 赛季")));
    }

    private void assertUserFacing(String answer) {
        assertThat(answer)
                .doesNotContain("后端确定性")
                .doesNotContain("阻断原因")
                .doesNotContain("数据库速查")
                .doesNotContain("引用校验")
                .doesNotContain("模型解释");
    }

    private AiChatRequest request(String message, Long editionId) {
        return new AiChatRequest(message, null, editionId, null, "EDITION_DETAIL");
    }
}

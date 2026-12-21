package com.campus.contest.ai.client;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容聊天客户端（vLLM / Ollama）。
 *
 * <p>只依赖 JDK HttpClient，不新增 Maven 依赖。请求体支持 JSON Schema
 * 结构化输出与工具定义，响应解析保守：任何网络/HTTP/JSON 异常统一转为
 * 50001，由编排层降级为确定性回答。</p>
 */
@Slf4j
@Component
public class OpenAiCompatibleChatClient implements ChatModelClient {

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleChatClient(AiProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public ChatCompletionResult complete(ChatCompletionRequest request) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", properties.getChatModel());
            body.put("messages", request.messages().stream()
                    .map(this::toMessageMap)
                    .toList());
            body.put("temperature", request.temperature());
            body.put("max_tokens", request.maxTokens());
            body.put("stream", false);
            if (StringUtils.hasText(request.jsonSchemaName()) && request.jsonSchema() != null) {
                Map<String, Object> jsonSchema = new LinkedHashMap<>();
                jsonSchema.put("name", request.jsonSchemaName());
                jsonSchema.put("strict", true);
                jsonSchema.put("schema", request.jsonSchema());
                body.put("response_format", Map.of("type", "json_schema", "json_schema", jsonSchema));
            }
            if (request.tools() != null && !request.tools().isEmpty()) {
                body.put("tools", request.tools());
                body.put("tool_choice", request.toolChoice() == null ? "auto" : request.toolChoice());
            }
            // 托管 Qwen3 默认开启思考模式，思考标记会混入 content 并破坏 JSON 输出，故按需显式关闭。
            if (StringUtils.hasText(properties.getChatEnableThinking())) {
                body.put("enable_thinking",
                        Boolean.parseBoolean(properties.getChatEnableThinking().trim()));
            }

            HttpRequest.Builder httpRequestBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(join(properties.getChatBaseUrl(), "/chat/completions")))
                    .timeout(properties.getChatTimeout() == null
                            ? Duration.ofSeconds(30)
                            : properties.getChatTimeout())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
            if (StringUtils.hasText(properties.getChatApiKey())) {
                httpRequestBuilder.header("Authorization", "Bearer " + properties.getChatApiKey());
            }
            HttpRequest httpRequest = httpRequestBuilder.build();

            HttpResponse<String> response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            // 托管通道会按分钟限流（429，Service 50602 TPM limit）或临时不可用（503）。
            // 3s/9s 的短退避在同一分钟内重试仍会撞上限额，改为 10s/30s：退避后基本落到新的计数窗口。
            int retries = 0;
            long backoffMs = 10000;
            while ((response.statusCode() == 429 || response.statusCode() == 503) && retries < 2) {
                retries++;
                log.warn("chat model throttled status={}, retry {}/2 in {}ms",
                        response.statusCode(), retries, backoffMs);
                Thread.sleep(backoffMs);
                backoffMs *= 3;
                response = httpClient.send(
                        httpRequest,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
                );
            }
            long latency = System.currentTimeMillis() - start;
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("chat model returned non-2xx status={}", response.statusCode());
                throw unavailable();
            }
            return parse(response.body(), latency);
        } catch (BizException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception exception) {
            log.warn("chat model call failed: {}", exception.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private Map<String, Object> toMessageMap(ChatMessage message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", message.role());
        if (message.hasToolCalls()) {
            map.put("content", message.content() == null ? "" : message.content());
            List<Map<String, Object>> calls = new ArrayList<>();
            for (ToolCall call : message.toolCalls()) {
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", call.name());
                function.put("arguments", call.arguments() == null ? "{}" : call.arguments());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", call.id());
                item.put("type", "function");
                item.put("function", function);
                calls.add(item);
            }
            map.put("tool_calls", calls);
        } else {
            map.put("content", message.content() == null ? "" : message.content());
            if (StringUtils.hasText(message.toolCallId())) {
                map.put("tool_call_id", message.toolCallId());
            }
        }
        return map;
    }

    private ChatCompletionResult parse(String raw, long latency) throws Exception {
        JsonNode root = objectMapper.readTree(raw);
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw unavailable();
        }
        JsonNode first = choices.get(0);
        JsonNode message = first.path("message");
        String content = message.path("content").isTextual()
                ? message.path("content").asText()
                : null;
        List<ToolCall> toolCalls = new ArrayList<>();
        JsonNode calls = message.path("tool_calls");
        if (calls.isArray()) {
            for (JsonNode call : calls) {
                JsonNode function = call.path("function");
                toolCalls.add(new ToolCall(
                        call.path("id").asText(""),
                        function.path("name").asText(""),
                        function.path("arguments").asText("{}")
                ));
            }
        }
        JsonNode usage = root.path("usage");
        String finishReason = first.path("finish_reason").isTextual()
                ? first.path("finish_reason").asText()
                : "stop";
        return new ChatCompletionResult(
                content,
                toolCalls,
                usage.path("prompt_tokens").asInt(0),
                usage.path("completion_tokens").asInt(0),
                latency,
                finishReason
        );
    }

    private static String join(String baseUrl, String path) {
        String base = baseUrl == null ? "http://127.0.0.1:8001/v1" : baseUrl;
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }

    private static BizException unavailable() {
        return new BizException(
                ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                ErrorCode.AI_SERVICE_UNAVAILABLE.getMessage()
        );
    }
}

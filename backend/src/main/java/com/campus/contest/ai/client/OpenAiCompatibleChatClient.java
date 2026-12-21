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

    /** 模型服务与超时配置，地址、模型名、API Key、超时和思考模式开关均来自此对象。 */
    private final AiProperties properties;
    /** 用于序列化请求体与解析响应 JSON 的公共 ObjectMapper。 */
    private final ObjectMapper objectMapper;
    /** 复用的 JDK HttpClient，仅设置 3 秒建连超时，单次请求超时由每个 HttpRequest 指定。 */
    private final HttpClient httpClient;

    /**
     * 创建客户端实例并初始化 JDK HttpClient（建连超时 3 秒）。
     */
    public OpenAiCompatibleChatClient(AiProperties properties, ObjectMapper objectMapper) {
        // 保存注入的 AI 配置对象，后续请求地址、模型名、超时和密钥都从这里读取
        this.properties = properties;
        // 保存公共 ObjectMapper，用来序列化请求体和解析响应 JSON
        this.objectMapper = objectMapper;
        // 创建并复用 JDK HttpClient：只设置 3 秒建连超时，单次请求超时由每个 HttpRequest 单独指定
        this.httpClient = HttpClient.newBuilder()
                // 建立 TCP 连接最多等 3 秒，避免网络不通时长期挂起
                .connectTimeout(Duration.ofSeconds(3))
                // 完成 HttpClient 实例构建
                .build();
    }

    /**
     * 向 OpenAI 兼容端点发起一次非流式聊天补全。
     *
     * <p>步骤：组装请求体（含可选 json_schema 结构化输出、tools 定义与 enable_thinking 开关）
     * → 携带可选 Bearer 鉴权发送 POST → 对 429/503 做两次退避重试（10s、30s）
     * → 非 2xx 或解析失败统一抛出 AI 服务不可用（50001）。</p>
     *
     * <p>重试间隔刻意放大到 10s/30s：托管通道按分钟限流，短退避会在同一计数窗口内
     * 继续撞限额。线程被中断时恢复中断标记并抛出不可用异常。</p>
     */
    @Override
    public ChatCompletionResult complete(ChatCompletionRequest request) {
        // 记录请求开始时间，稍后用它和响应到达时间算出本次调用的总延迟
        long start = System.currentTimeMillis();
        // 以下整个调用过程统一捕获异常，任何失败都转为 50001
        try {
            // 用有序 Map 组装请求体，保证字段顺序稳定、便于排查问题
            Map<String, Object> body = new LinkedHashMap<>();
            // 指定要调用的聊天模型名称（来自配置，例如 Qwen3）
            body.put("model", properties.getChatModel());
            // 把内部消息列表逐条转成 OpenAI 协议格式并作为 messages 字段
            body.put("messages", request.messages().stream()
                    // 每条 ChatMessage 调用 toMessageMap 转成 role/content/tool_calls 结构
                    .map(this::toMessageMap)
                    // 收集成不可变列表，作为请求 JSON 的 messages 数组
                    .toList());
            // 传入采样温度，控制回答的随机程度
            body.put("temperature", request.temperature());
            // 限制模型最多生成的 token 数，防止响应过长
            body.put("max_tokens", request.maxTokens());
            // 显式关闭流式输出，本次是一次性拿完整响应
            body.put("stream", false);
            // 只有调用方同时给了 schema 名称和 schema 定义时，才启用 JSON Schema 结构化输出
            if (StringUtils.hasText(request.jsonSchemaName()) && request.jsonSchema() != null) {
                // 组装 OpenAI 要求的 json_schema 描述对象
                Map<String, Object> jsonSchema = new LinkedHashMap<>();
                // 结构化输出格式的名称，由调用方指定
                jsonSchema.put("name", request.jsonSchemaName());
                // 开启严格模式，要求模型输出严格符合给定 schema
                jsonSchema.put("strict", true);
                // 放入具体的 JSON Schema 定义
                jsonSchema.put("schema", request.jsonSchema());
                // 把 response_format 设为 json_schema 类型并挂上刚组装的描述对象
                body.put("response_format", Map.of("type", "json_schema", "json_schema", jsonSchema));
            }
            // 调用方传了工具定义且非空时，才向模型声明可用的 function calling 工具
            if (request.tools() != null && !request.tools().isEmpty()) {
                // 放入工具列表，供模型决定是否调用
                body.put("tools", request.tools());
                // 指定工具选择策略：调用方未指定时默认 auto，由模型自行决定是否调用
                body.put("tool_choice", request.toolChoice() == null ? "auto" : request.toolChoice());
            }
            // 托管 Qwen3 默认开启思考模式，思考标记会混入 content 并破坏 JSON 输出，故按需显式关闭。
            if (StringUtils.hasText(properties.getChatEnableThinking())) {
                // 配置里显式写了 enable_thinking 开关时，去空白并解析成布尔值写入请求体
                body.put("enable_thinking",
                        Boolean.parseBoolean(properties.getChatEnableThinking().trim()));
            }

            // 开始构建 HTTP POST 请求
            HttpRequest.Builder httpRequestBuilder = HttpRequest.newBuilder()
                    // 请求地址 = 基础地址拼接 /chat/completions，并去掉尾部多余斜杠
                    .uri(URI.create(join(properties.getChatBaseUrl(), "/chat/completions")))
                    // 单次请求超时时间：未配置时默认 30 秒
                    .timeout(properties.getChatTimeout() == null
                            ? Duration.ofSeconds(30)
                            : properties.getChatTimeout())
                    // 声明请求体是 JSON 格式
                    .header("Content-Type", "application/json")
                    // 声明期望响应是 JSON 格式
                    .header("Accept", "application/json")
                    // 以 UTF-8 把整个请求体序列化成 JSON 字符串作为 POST 正文
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
            // 配置了 API Key 时才追加 Bearer 鉴权头，未配置则不发送该请求头
            if (StringUtils.hasText(properties.getChatApiKey())) {
                // 按 OpenAI 约定在 Authorization 头里携带 Bearer 令牌
                httpRequestBuilder.header("Authorization", "Bearer " + properties.getChatApiKey());
            }
            // 构建出最终不可变的 HttpRequest 对象
            HttpRequest httpRequest = httpRequestBuilder.build();

            // 发送请求并同步等待响应，响应体按 UTF-8 字符串读取
            HttpResponse<String> response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            // 托管通道会按分钟限流（429，Service 50602 TPM limit）或临时不可用（503）。
            // 3s/9s 的短退避在同一分钟内重试仍会撞上限额，改为 10s/30s：退避后基本落到新的计数窗口。
            // 已重试次数，初始为 0
            int retries = 0;
            // 首次退避等待时长 10 秒，之后每次乘以 3（变成 30 秒）
            long backoffMs = 10000;
            // 遇到限流 429 或临时不可用 503 时最多重试 2 次
            while ((response.statusCode() == 429 || response.statusCode() == 503) && retries < 2) {
                // 重试计数加一
                retries++;
                // 记录限流重试告警，包含状态码、第几次重试和本次等待毫秒数
                log.warn("chat model throttled status={}, retry {}/2 in {}ms",
                        response.statusCode(), retries, backoffMs);
                // 休眠等待退避时间，避开当前限流计数窗口
                Thread.sleep(backoffMs);
                // 下一次退避时间放大 3 倍（10s → 30s）
                backoffMs *= 3;
                // 用同一个请求对象重新发送，并用新响应覆盖旧响应
                response = httpClient.send(
                        httpRequest,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
                );
            }
            // 计算从发起请求到拿到最终响应所耗费的毫秒数
            long latency = System.currentTimeMillis() - start;
            // 最终状态码不在 200~299 区间说明调用失败
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // 记录非 2xx 状态码告警，不打印响应正文避免泄露敏感内容
                log.warn("chat model returned non-2xx status={}", response.statusCode());
                // 抛出统一的 AI 服务不可用异常（50001）
                throw unavailable();
            }
            // 响应成功，解析响应体并连同本次延迟一起封装成结果返回
            return parse(response.body(), latency);
        } catch (BizException exception) {
            // 业务异常（如上面抛出的 50001）原样向上抛出，不重复包装
            throw exception;
        } catch (InterruptedException exception) {
            // 线程被中断时恢复中断标记，让上层能感知到任务被取消
            Thread.currentThread().interrupt();
            // 对外仍按 AI 服务不可用（50001）处理
            throw unavailable();
        } catch (Exception exception) {
            // 网络或 JSON 等其它异常只记录异常类名，避免日志泄露请求内容
            log.warn("chat model call failed: {}", exception.getClass().getSimpleName());
            // 统一转换为 AI 服务不可用异常（50001），由编排层降级为确定性回答
            throw unavailable();
        }
    }

    /**
     * 把内部 {@link ChatMessage} 转换为 OpenAI 协议的消息 Map。
     *
     * <p>assistant 工具调用消息需要输出 tool_calls 数组（每个调用含 id/type/function），
     * 并把 null content 归一化为空字符串；其余消息输出 content，tool 角色额外携带 tool_call_id。</p>
     */
    private Map<String, Object> toMessageMap(ChatMessage message) {
        // 新建有序 Map 表示单条 OpenAI 消息
        Map<String, Object> map = new LinkedHashMap<>();
        // 写入消息角色（system/user/assistant/tool）
        map.put("role", message.role());
        // assistant 消息带有工具调用时，需要额外输出 tool_calls 数组
        if (message.hasToolCalls()) {
            // 有工具调用时 content 允许为空，这里把 null 归一化为空字符串以符合协议
            map.put("content", message.content() == null ? "" : message.content());
            // 用于收集每个工具调用转换后的协议结构
            List<Map<String, Object>> calls = new ArrayList<>();
            // 遍历模型请求的每个工具调用
            for (ToolCall call : message.toolCalls()) {
                // 组装 function 子对象（函数名与参数）
                Map<String, Object> function = new LinkedHashMap<>();
                // 写入工具/函数名
                function.put("name", call.name());
                // 写入参数 JSON 字符串，参数缺失时用空对象 "{}" 兜底
                function.put("arguments", call.arguments() == null ? "{}" : call.arguments());
                // 组装单个 tool_call 条目
                Map<String, Object> item = new LinkedHashMap<>();
                // 写入调用唯一 ID，后续 tool 消息靠它对应回本次调用
                item.put("id", call.id());
                // 调用类型固定为 function
                item.put("type", "function");
                // 挂上刚组装的函数名与参数
                item.put("function", function);
                // 把该条目加入工具调用列表
                calls.add(item);
            }
            // 把工具调用列表写入消息的 tool_calls 字段
            map.put("tool_calls", calls);
        } else {
            // 普通消息直接写 content，null 时同样归一化为空字符串
            map.put("content", message.content() == null ? "" : message.content());
            // tool 角色消息若带 tool_call_id，则写入以关联对应的工具调用
            if (StringUtils.hasText(message.toolCallId())) {
                // 写入 tool_call_id 字段
                map.put("tool_call_id", message.toolCallId());
            }
        }
        // 返回供请求体序列化的单条消息结构
        return map;
    }

    /**
     * 解析 /chat/completions 响应体。
     *
     * <p>只取 choices[0]：content 仅当为文本节点时才保留，否则为 null；
     * tool_calls 逐项提取 id/name/arguments（缺失字段使用空串或 "{}" 兜底）；
     * usage 与 finish_reason 缺失时分别回退为 0 和 "stop"。
     * choices 缺失或为空时视为响应非法，抛出 AI 服务不可用。</p>
     */
    private ChatCompletionResult parse(String raw, long latency) throws Exception {
        // 把响应原文解析成 JSON 树
        JsonNode root = objectMapper.readTree(raw);
        // 取出 choices 数组节点（字段缺失时是 MissingNode）
        JsonNode choices = root.path("choices");
        // choices 不是数组或为空说明响应结构非法
        if (!choices.isArray() || choices.isEmpty()) {
            // 抛 AI 服务不可用（50001），交给上层降级处理
            throw unavailable();
        }
        // 只取第一个候选回答
        JsonNode first = choices.get(0);
        // 取出该候选的 message 节点
        JsonNode message = first.path("message");
        // content 仅在是文本节点时才取值，否则保持 null（例如纯工具调用场景）
        String content = message.path("content").isTextual()
                ? message.path("content").asText()
                : null;
        // 用于收集模型请求的工具调用
        List<ToolCall> toolCalls = new ArrayList<>();
        // 取出 message 里的 tool_calls 节点
        JsonNode calls = message.path("tool_calls");
        // 只有 tool_calls 是数组时才逐个解析
        if (calls.isArray()) {
            // 遍历每个工具调用条目
            for (JsonNode call : calls) {
                // 取出 function 子节点（含 name 与 arguments）
                JsonNode function = call.path("function");
                // 按 id/name/arguments 提取，缺失字段分别用空串、空串、"{}" 兜底
                toolCalls.add(new ToolCall(
                        call.path("id").asText(""),
                        function.path("name").asText(""),
                        function.path("arguments").asText("{}")
                ));
            }
        }
        // 取出 usage 节点用于统计 token 消耗
        JsonNode usage = root.path("usage");
        // finish_reason 仅在是文本节点时取值，否则默认 "stop"
        String finishReason = first.path("finish_reason").isTextual()
                ? first.path("finish_reason").asText()
                : "stop";
        // 组装最终结果：正文、工具调用、输入/输出 token、延迟与结束原因
        return new ChatCompletionResult(
                content,
                toolCalls,
                usage.path("prompt_tokens").asInt(0),
                usage.path("completion_tokens").asInt(0),
                latency,
                finishReason
        );
    }

    /**
     * 拼接基础地址与接口路径；baseUrl 为空时回退到本地默认地址，并去掉重复的尾部斜杠。
     */
    private static String join(String baseUrl, String path) {
        // baseUrl 未配置时回退到本地默认的 OpenAI 兼容地址
        String base = baseUrl == null ? "http://127.0.0.1:8001/v1" : baseUrl;
        // 去掉基础地址末尾可能多余的 "/"，再拼接接口路径，避免出现双斜杠
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }

    /**
     * 构造统一的 AI 服务不可用异常（错误码 50001），不暴露底层网络或服务端细节。
     */
    private static BizException unavailable() {
        // 用统一错误码 50001 及其默认文案构造业务异常
        return new BizException(
                ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                ErrorCode.AI_SERVICE_UNAVAILABLE.getMessage()
        );
    }
}

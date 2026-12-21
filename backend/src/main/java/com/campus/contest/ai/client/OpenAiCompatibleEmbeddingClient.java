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
 * OpenAI 兼容 Embedding 客户端（Xinference / TEI 暴露的 BGE-M3）。
 */
@Slf4j
@Component
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

    /** Embedding 服务配置，包含基础地址、模型名与可选 API Key。 */
    private final AiProperties properties;
    /** 用于序列化请求体与解析响应 JSON 的公共 ObjectMapper。 */
    private final ObjectMapper objectMapper;
    /** 复用的 JDK HttpClient，仅设置 3 秒建连超时。 */
    private final HttpClient httpClient;

    /**
     * 创建客户端实例并初始化 JDK HttpClient（建连超时 3 秒）。
     */
    public OpenAiCompatibleEmbeddingClient(AiProperties properties, ObjectMapper objectMapper) {
        // 保存注入的 AI 配置对象，后续请求地址、模型名和密钥都从这里读取
        this.properties = properties;
        // 保存公共 ObjectMapper，用来序列化请求体和解析响应 JSON
        this.objectMapper = objectMapper;
        // 创建并复用 JDK HttpClient：只设置 3 秒建连超时
        this.httpClient = HttpClient.newBuilder()
                // 建立 TCP 连接最多等 3 秒，避免网络不通时长期挂起
                .connectTimeout(Duration.ofSeconds(3))
                // 完成 HttpClient 实例构建
                .build();
    }

    /**
     * 调用 OpenAI 兼容 /embeddings 接口批量计算向量。
     *
     * <p>入参为空直接返回空列表，不发起网络请求；请求超时固定 30 秒，可选 Bearer 鉴权。
     * 非 2xx、响应结构不合法、网络异常或线程中断均转为 AI 服务不可用（50001），
     * 线程中断时恢复中断标记。</p>
     */
    @Override
    public List<float[]> embed(List<String> texts) {
        // 入参为 null 或空列表时直接返回空结果，不发起网络请求
        if (texts == null || texts.isEmpty()) {
            // 没有文本需要向量化，直接返回空列表
            return List.of();
        }
        // 以下整个调用过程统一捕获异常，任何失败都转为 50001
        try {
            // 用有序 Map 组装请求体
            Map<String, Object> body = new LinkedHashMap<>();
            // 指定要调用的 Embedding 模型名称（来自配置）
            body.put("model", properties.getEmbedModel());
            // 放入待计算向量的文本列表，批量一次请求
            body.put("input", texts);
            // 开始构建 HTTP POST 请求
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    // 请求地址 = 基础地址拼接 /embeddings，并去掉尾部多余斜杠
                    .uri(URI.create(join(properties.getEmbedBaseUrl(), "/embeddings")))
                    // 单次请求超时固定 30 秒
                    .timeout(Duration.ofSeconds(30))
                    // 声明请求体是 JSON 格式
                    .header("Content-Type", "application/json")
                    // 声明期望响应是 JSON 格式
                    .header("Accept", "application/json")
                    // 以 UTF-8 把请求体序列化成 JSON 字符串作为 POST 正文
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
            // 配置了 API Key 时才追加 Bearer 鉴权头
            if (StringUtils.hasText(properties.getEmbedApiKey())) {
                // 按 OpenAI 约定在 Authorization 头里携带 Bearer 令牌
                builder.header("Authorization", "Bearer " + properties.getEmbedApiKey());
            }
            // 发送请求并同步等待响应，响应体按 UTF-8 字符串读取
            HttpResponse<String> response = httpClient.send(
                    builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            // 状态码不在 200~299 区间说明调用失败
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // 记录非 2xx 状态码告警，不打印响应正文
                log.warn("embedding service returned non-2xx status={}", response.statusCode());
                // 抛出统一的 AI 服务不可用异常（50001）
                throw unavailable();
            }
            // 响应成功，按入参文本数量解析出对应数量的向量
            return parse(response.body(), texts.size());
        } catch (BizException exception) {
            // 业务异常（如上面抛出的 50001）原样向上抛出，不重复包装
            throw exception;
        } catch (InterruptedException exception) {
            // 线程被中断时恢复中断标记，让上层能感知任务被取消
            Thread.currentThread().interrupt();
            // 对外仍按 AI 服务不可用（50001）处理
            throw unavailable();
        } catch (Exception exception) {
            // 网络或 JSON 等其它异常只记录异常类名，避免日志泄露请求内容
            log.warn("embedding call failed: {}", exception.getClass().getSimpleName());
            // 统一转换为 AI 服务不可用异常（50001）
            throw unavailable();
        }
    }

    /**
     * 解析 /embeddings 响应体，按入参数量 expected 取回对应数量的向量。
     *
     * <p>严格按索引 0..expected-1 读取 data[index].embedding；任一条目缺失或不是数组
     * 都视为响应非法并抛出 AI 服务不可用，避免返回与输入错位的向量。</p>
     */
    private List<float[]> parse(String raw, int expected) throws Exception {
        // 把响应原文解析成 JSON 树
        JsonNode root = objectMapper.readTree(raw);
        // 取出 data 节点（存放向量结果数组）
        JsonNode data = root.path("data");
        // data 不是数组说明响应结构非法
        if (!data.isArray()) {
            // 抛 AI 服务不可用（50001）
            throw unavailable();
        }
        // 用于按入参顺序收集解析出的向量
        List<float[]> result = new ArrayList<>();
        // 严格按 0..expected-1 的索引逐个读取，避免返回与输入错位的向量
        for (int index = 0; index < expected; index++) {
            // 索引在 data 范围内才取对应条目，越界则为 null
            JsonNode item = index < data.size() ? data.get(index) : null;
            // 条目存在才读取 embedding 字段，否则为 null
            JsonNode embedding = item == null ? null : item.path("embedding");
            // embedding 缺失或不是数组说明响应非法
            if (embedding == null || !embedding.isArray()) {
                // 抛 AI 服务不可用（50001）
                throw unavailable();
            }
            // 按维度数量创建 float 数组存放该条向量
            float[] vector = new float[embedding.size()];
            // 逐个维度把 JSON 数值转成 float
            for (int i = 0; i < embedding.size(); i++) {
                // 先按 double 读出再强转为 float 写入数组
                vector[i] = (float) embedding.get(i).asDouble();
            }
            // 把解析好的向量加入结果列表
            result.add(vector);
        }
        // 返回与入参顺序一一对应的向量列表
        return result;
    }

    /**
     * 拼接基础地址与接口路径；baseUrl 为空时回退到本地默认地址，并去掉重复的尾部斜杠。
     */
    private static String join(String baseUrl, String path) {
        // baseUrl 未配置时回退到本地默认的 Embedding 服务地址
        String base = baseUrl == null ? "http://127.0.0.1:9997/v1" : baseUrl;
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

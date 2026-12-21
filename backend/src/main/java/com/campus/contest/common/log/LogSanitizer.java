package com.campus.contest.common.log;

import com.campus.contest.common.Result;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AOP 参数和日志详情统一脱敏工具。
 *
 * <p>该组件是日志安全边界的最后一道闸门，负责处理三类风险：</p>
 * <ol>
 *   <li><b>字段泄露</b>：按字段名递归识别 password、otp、captcha、token、authorization、
 *       cookie、secret、email_code，命中后只保留固定占位符；</li>
 *   <li><b>不可序列化或超大对象</b>：过滤 Servlet 对象、MultipartFile、字节数组、输入输出流和
 *       BindingResult，并在序列化后按 2,000 字符上限生成合法的 JSON 摘要；</li>
 *   <li><b>返回值泄露</b>：不记录完整响应体，只提取 upload_id、file_id、submission_id 等
 *       明确允许追踪的 ID。</li>
 * </ol>
 *
 * <p>脱敏策略在写入文件日志和写入 sys_oper_log 前复用，避免两条链路出现不同口径。</p>
 */
@Component
@RequiredArgsConstructor
public class LogSanitizer {

    /** 命中敏感字段时写入的固定占位符，确保日志结构仍可解析但不暴露原值。 */
    public static final String REDACTED = "[REDACTED]";
    /** 对象无法序列化为 JSON 时的安全降级文本，不返回对象 toString。 */
    public static final String UNSERIALIZABLE = "[UNSERIALIZABLE]";

    /** 单条参数日志最大长度，超过后仍保持合法 JSON，只保留尽量多的前缀摘要。 */
    public static final int MAX_PAYLOAD_LENGTH = 2_000;
    /**
     * 返回值中允许保留的追踪性 ID。
     *
     * <p>只允许 ID 进入日志，不记录文件名、错误详情、业务正文或其他可能含个人信息的内容。</p>
     */
    private static final List<String> SAFE_RESPONSE_IDS = List.of(
            "upload_id",
            "file_id",
            "submission_id",
            "edition_id",
            "id"
    );

    /** Spring 统一配置的 Jackson 实例；用于对象转 JSON 树、递归脱敏和摘要序列化。 */
    private final ObjectMapper objectMapper;

    /**
     * 生成用于 AOP 日志的参数摘要。
     *
     * @param parameterNames 代理方法参数名，缺失时使用 argN
     * @param arguments 原始方法入参，只在内存中使用
     * @param logParams 注解是否允许记录参数
     * @param result 方法返回值，仅抽取安全 ID
     * @return 脱敏并截断后的 JSON；没有任何可记录内容时返回 null
     */
    public String sanitizePayload(
            String[] parameterNames,
            Object[] arguments,
            boolean logParams,
            Object result
    ) {
        ObjectNode root = objectMapper.createObjectNode();
        if (logParams && arguments != null && arguments.length > 0) {
            ObjectNode requestNode = objectMapper.createObjectNode();
            for (int index = 0; index < arguments.length; index++) {
                String name = parameterName(parameterNames, index);
                Object value = arguments[index];
                // 先按参数名判断，再尝试对象内部递归脱敏；两步都执行，防止匿名参数绕过。
                if (isSensitiveKey(name)) {
                    requestNode.put(name, REDACTED);
                    continue;
                }
                if (isExcluded(value)) {
                    continue;
                }
                requestNode.set(name, sanitizeValue(value));
            }
            if (!requestNode.isEmpty()) {
                root.set("arguments", requestNode);
            }
        }

        ObjectNode responseIds = extractSafeIds(result);
        if (!responseIds.isEmpty()) {
            root.set("response_ids", responseIds);
        }
        return toJson(root);
    }

    /**
     * 对已经落库或准备展示的 JSON 字符串再次脱敏。
     *
     * <p>EP-122 读取历史日志时会再次调用，形成“写入时脱敏、输出时复验”的双保险。
     * 非法 JSON 不原样返回，统一返回 UNSERIALIZABLE，避免旧数据或损坏数据泄露。</p>
     */
    public String sanitizeJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            redact(root);
            return toJson(root);
        } catch (Exception ignored) {
            return UNSERIALIZABLE;
        }
    }

    /**
     * 判断字段名是否属于敏感字段。
     *
     * <p>使用包含匹配而不是精确匹配，可覆盖 password_hash、refresh_token、X-Authorization
     * 等常见变体；比较前统一转小写，避免大小写绕过。</p>
     */
    public boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT);
        return normalized.contains("password")
                || normalized.contains("pwd")
                || normalized.contains("otp")
                || normalized.contains("captcha")
                || normalized.contains("token")
                || normalized.contains("authorization")
                || normalized.contains("cookie")
                || normalized.contains("secret")
                || normalized.contains("email_code");
    }

    /** 为反射参数名缺失的接口生成稳定键名，保证摘要仍可读且不泄露参数位置业务含义。 */
    private String parameterName(String[] parameterNames, int index) {
        if (parameterNames != null
                && index < parameterNames.length
                && parameterNames[index] != null
                && !parameterNames[index].isBlank()) {
            return parameterNames[index];
        }
        return "arg" + index;
    }

    /** 明确排除无法安全序列化或体积不可控的框架对象，避免读取上传流导致副作用。 */
    private boolean isExcluded(Object value) {
        return value instanceof HttpServletRequest
                || value instanceof HttpServletResponse
                || value instanceof MultipartFile
                || value instanceof byte[]
                || value instanceof InputStream
                || value instanceof OutputStream
                || value instanceof BindingResult;
    }

    /**
     * 将单个参数转换为 JSON 节点后执行递归脱敏。
     *
     * <p>序列化失败时只保留固定占位符，不回退调用对象的 toString，避免实体或异常对象
     * 把内部字段带入日志。</p>
     */
    private JsonNode sanitizeValue(Object value) {
        if (value == null) {
            return NullNode.getInstance();
        }
        try {
            JsonNode node = objectMapper.valueToTree(value);
            redact(node);
            return node;
        } catch (Exception ignored) {
            return TextNode.valueOf(UNSERIALIZABLE);
        }
    }

    /**
     * 从统一响应 Result.data 中提取少量允许追踪的 ID。
     *
     * <p>该方法只接受标量值，不接受嵌套对象和数组，防止响应结构变化时意外记录业务明细。</p>
     */
    private ObjectNode extractSafeIds(Object result) {
        Object data = result instanceof Result<?> response ? response.getData() : result;
        ObjectNode ids = objectMapper.createObjectNode();
        if (data == null) {
            return ids;
        }
        try {
            JsonNode root = objectMapper.valueToTree(data);
            if (!root.isObject()) {
                return ids;
            }
            for (String key : SAFE_RESPONSE_IDS) {
                JsonNode value = root.get(key);
                if (value != null && value.isValueNode() && !value.isNull()) {
                    String text = value.asText();
                    if (!text.isBlank()) {
                        ids.put(key, text);
                    }
                }
            }
        } catch (Exception ignored) {
            return ids;
        }
        return ids;
    }

    /**
     * 递归遍历 JSON 树并原地替换敏感字段。
     *
     * <p>对象逐字段检查，数组逐元素递归，因此嵌套 DTO 和列表中的敏感字段都能被识别。
     * 对命中字段直接替换为 REDACTED，不再向下遍历其原值。</p>
     */
    private void redact(JsonNode node) {
        if (node instanceof ObjectNode objectNode) {
            Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isSensitiveKey(entry.getKey())) {
                    objectNode.set(entry.getKey(), TextNode.valueOf(REDACTED));
                } else {
                    redact(entry.getValue());
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            arrayNode.forEach(this::redact);
        }
    }

    /** 将脱敏节点转成 JSON，并按固定上限压缩成仍可解析的摘要。 */
    private String toJson(JsonNode node) {
        if (node == null || node.isNull() || (node.isObject() && node.isEmpty())) {
            return null;
        }
        try {
            String serialized = objectMapper.writeValueAsString(node);
            return serialized.length() <= MAX_PAYLOAD_LENGTH
                    ? serialized
                    : summarize(serialized);
        } catch (Exception ignored) {
            return UNSERIALIZABLE;
        }
    }

    /**
     * 对超长 JSON 做二分截断。
     *
     * <p>不是简单截取字符串，而是寻找一个仍能被 Jackson 正常序列化的最长前缀，
     * 再包在 {@code truncated/preview} 对象中，确保日志消费者拿到的始终是 JSON 对象。</p>
     */
    private String summarize(String serialized) {
        int low = 0;
        int high = Math.min(serialized.length(), MAX_PAYLOAD_LENGTH);
        String best = fallbackSummary();
        while (low <= high) {
            int middle = (low + high) >>> 1;
            String candidate = summaryJson(serialized.substring(0, middle));
            if (candidate.length() <= MAX_PAYLOAD_LENGTH) {
                best = candidate;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return best;
    }

    /** 构造可序列化的截断摘要；预览长度已由二分搜索结果控制。 */
    private String summaryJson(String preview) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("truncated", true);
        summary.put("preview", preview);
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (Exception ignored) {
            return fallbackSummary();
        }
    }

    /** 极端序列化失败时的固定最小结果，不包含原始内容。 */
    private String fallbackSummary() {
        return "{\"truncated\":true,\"preview\":\"\"}";
    }
}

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
 */
@Component
@RequiredArgsConstructor
public class LogSanitizer {

    public static final String REDACTED = "[REDACTED]";
    public static final String UNSERIALIZABLE = "[UNSERIALIZABLE]";

    public static final int MAX_PAYLOAD_LENGTH = 2_000;
    private static final List<String> SAFE_RESPONSE_IDS = List.of(
            "upload_id",
            "file_id",
            "submission_id",
            "edition_id",
            "id"
    );

    private final ObjectMapper objectMapper;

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

    private String parameterName(String[] parameterNames, int index) {
        if (parameterNames != null
                && index < parameterNames.length
                && parameterNames[index] != null
                && !parameterNames[index].isBlank()) {
            return parameterNames[index];
        }
        return "arg" + index;
    }

    private boolean isExcluded(Object value) {
        return value instanceof HttpServletRequest
                || value instanceof HttpServletResponse
                || value instanceof MultipartFile
                || value instanceof byte[]
                || value instanceof InputStream
                || value instanceof OutputStream
                || value instanceof BindingResult;
    }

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

    private String fallbackSummary() {
        return "{\"truncated\":true,\"preview\":\"\"}";
    }
}

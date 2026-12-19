package com.campus.contest.ai.guard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 模型 JSON 响应解析器。与引用校验分开：本类只判断整次响应能否解析为合法
 * segments[]，供“整次响应解析成功率”指标使用。
 */
@Component
@RequiredArgsConstructor
public class ModelAnswerParser {

    private static final Set<String> KINDS = Set.of("DOC", "DB", "TRANSITION");

    private final ObjectMapper objectMapper;

    public List<ModelSegment> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ModelAnswerParseException("模型响应为空");
        }
        String cleaned = stripFence(raw.trim());
        JsonNode root;
        try {
            root = objectMapper.readTree(cleaned);
        } catch (Exception exception) {
            throw new ModelAnswerParseException("模型响应不是合法 JSON", exception);
        }
        JsonNode segments = root.path("segments");
        if (!segments.isArray() || segments.isEmpty()) {
            throw new ModelAnswerParseException("segments 缺失或为空");
        }
        List<ModelSegment> result = new ArrayList<>();
        for (JsonNode node : segments) {
            String kind = node.path("kind").asText("");
            if (!KINDS.contains(kind)) {
                throw new ModelAnswerParseException("未知 segment.kind: " + kind);
            }
            String text = node.path("text").asText("");
            if (text.isBlank()) {
                throw new ModelAnswerParseException("segment.text 为空");
            }
            // 依据字段（chunk_ids / fact_keys）必须显式给出：缺字段的段落无法做引用校验，
            // 若放任通过会静默退化成整段拒答，这里直接判解析失败以触发一次修复重试。
            if ("DB".equals(kind) && !node.path("fact_keys").isArray()) {
                throw new ModelAnswerParseException("DB segment 缺 fact_keys 字段");
            }
            if ("DOC".equals(kind) && !node.path("chunk_ids").isArray()) {
                throw new ModelAnswerParseException("DOC segment 缺 chunk_ids 字段");
            }
            result.add(new ModelSegment(
                    kind,
                    text.trim(),
                    stringList(node.path("chunk_ids")),
                    stringList(node.path("fact_keys"))
            ));
        }
        return result;
    }

    private List<String> stringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual() && !item.asText().isBlank()) {
                values.add(item.asText().trim());
            }
        }
        return values;
    }

    private String stripFence(String raw) {
        if (!raw.startsWith("```")) {
            return raw;
        }
        int firstNewline = raw.indexOf('\n');
        int lastFence = raw.lastIndexOf("```");
        if (firstNewline < 0 || lastFence <= firstNewline) {
            return raw;
        }
        return raw.substring(firstNewline + 1, lastFence).trim();
    }
}

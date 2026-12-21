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

    /** 允许的 segment.kind 取值集合；出现其他值直接判为协议错误。 */
    private static final Set<String> KINDS = Set.of("DOC", "DB", "TRANSITION");

    private final ObjectMapper objectMapper;

    /**
     * 把模型原始文本解析为结构化 segment 列表。
     *
     * <p>步骤：空值检查 → 去除 Markdown 代码围栏 → JSON 解析 → 校验 segments 非空数组
     * → 逐项校验 kind 合法、text 非空白、DB 段必须带 fact_keys 数组、DOC 段必须带
     * chunk_ids 数组。任一校验失败都抛出 {@link ModelAnswerParseException}，
     * 由上层决定是否发起一次修复重试。</p>
     *
     * <p>要求依据字段显式给出而不是缺省为空：缺少依据的段落无法做引用校验，
     * 若放任通过会静默退化成整段拒答。</p>
     */
    public List<ModelSegment> parse(String raw) {
        // 模型原始响应为空或纯空白时直接判解析失败
        if (raw == null || raw.isBlank()) {
            // 响应内容为空，抛出解析异常
            throw new ModelAnswerParseException("模型响应为空");
        }
        // 先去掉首尾空白，再去掉可能包裹的 Markdown 代码围栏
        String cleaned = stripFence(raw.trim());
        // 声明 JSON 根节点变量，稍后在 try 中赋值
        JsonNode root;
        // 尝试把清理后的文本解析为 JSON 树
        try {
            // 把清理后的文本解析成 JSON 树
            root = objectMapper.readTree(cleaned);
        } catch (Exception exception) {
            // JSON 语法不合法时包装成解析异常，并保留原始异常作为原因
            throw new ModelAnswerParseException("模型响应不是合法 JSON", exception);
        }
        // 取出 segments 节点（字段缺失时是 MissingNode）
        JsonNode segments = root.path("segments");
        // segments 必须是非空数组，否则拿不到任何回答段落
        if (!segments.isArray() || segments.isEmpty()) {
            // 没有可用段落，抛出解析异常
            throw new ModelAnswerParseException("segments 缺失或为空");
        }
        // 用于收集解析出的结构化段落
        List<ModelSegment> result = new ArrayList<>();
        // 逐个遍历 segments 数组元素
        for (JsonNode node : segments) {
            // 读取段落类型 kind，缺失时按空串处理
            String kind = node.path("kind").asText("");
            // kind 不在允许集合内直接判协议错误
            if (!KINDS.contains(kind)) {
                // 段落类型不合法，抛出解析异常
                throw new ModelAnswerParseException("未知 segment.kind: " + kind);
            }
            // 读取段落正文 text，缺失时按空串处理
            String text = node.path("text").asText("");
            // 正文为空白同样判解析失败
            if (text.isBlank()) {
                // 段落正文为空，抛出解析异常
                throw new ModelAnswerParseException("segment.text 为空");
            }
            // 依据字段（chunk_ids / fact_keys）必须显式给出：缺字段的段落无法做引用校验，
            // 若放任通过会静默退化成整段拒答，这里直接判解析失败以触发一次修复重试。
            if ("DB".equals(kind) && !node.path("fact_keys").isArray()) {
                // DB 段缺少 fact_keys 数组，抛出解析异常
                throw new ModelAnswerParseException("DB segment 缺 fact_keys 字段");
            }
            // DOC 文档段必须显式带 chunk_ids 数组，否则判失败
            if ("DOC".equals(kind) && !node.path("chunk_ids").isArray()) {
                // DOC 段缺少 chunk_ids 数组，抛出解析异常
                throw new ModelAnswerParseException("DOC segment 缺 chunk_ids 字段");
            }
            // 组装段落对象：类型、去空白后的正文、chunk_ids 列表、fact_keys 列表
            result.add(new ModelSegment(
                    kind,
                    text.trim(),
                    stringList(node.path("chunk_ids")),
                    stringList(node.path("fact_keys"))
            ));
        }
        // 返回解析成功的全部段落
        return result;
    }

    /**
     * 把 JSON 数组节点提取为非空字符串列表：只接受文本节点并去除首尾空白，
     * 非数组或非文本元素会被忽略，不抛异常。
     */
    private List<String> stringList(JsonNode node) {
        // 节点为空或不是数组时直接返回空列表
        if (node == null || !node.isArray()) {
            // 不是数组就返回空列表
            return List.of();
        }
        // 用于收集合法的非空文本元素
        List<String> values = new ArrayList<>();
        // 遍历数组中的每个元素
        for (JsonNode item : node) {
            // 只接受文本节点且内容非空白的元素，其余忽略
            if (item.isTextual() && !item.asText().isBlank()) {
                // 去掉首尾空白后加入结果列表
                values.add(item.asText().trim());
            }
        }
        // 返回提取出的字符串列表
        return values;
    }

    /**
     * 去除模型偶尔包裹在 JSON 外的 Markdown 代码围栏（```json ... ```）。
     * 仅当以 ``` 开头且存在换行与闭合围栏时才截取中间内容，否则原样返回。
     */
    private String stripFence(String raw) {
        // 不是以 ``` 开头说明没有代码围栏，原样返回
        if (!raw.startsWith("```")) {
            // 没有代码围栏，原样返回
            return raw;
        }
        // 找到第一个换行位置，围栏语言标识（如 json）在它之前
        int firstNewline = raw.indexOf('\n');
        // 找到最后一个 ``` 的位置，即闭合围栏
        int lastFence = raw.lastIndexOf("```");
        // 没有换行或闭合围栏不在换行之后，说明围栏不完整，原样返回
        if (firstNewline < 0 || lastFence <= firstNewline) {
            // 围栏不完整，原样返回
            return raw;
        }
        // 截取首行围栏与闭合围栏之间的内容，并去掉首尾空白
        return raw.substring(firstNewline + 1, lastFence).trim();
    }
}

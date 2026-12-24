package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.Citation;
import com.campus.contest.ai.guard.GuardResult;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.ai.guard.ModelSegment;
import com.campus.contest.ai.support.DomainNounRule;
import com.campus.contest.ai.support.UserTimeText;
import com.campus.contest.module.knowledge.model.RetrievedChunk;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 结构化引用校验器。
 *
 * <p>DOC 必须引用本次命中的 c1..cN；DB 必须引用本轮事实键，文本中的数字/日期
 * 能在对应事实值中找到，且交付物名词（论文、专利等）必须在事实值中出现；
 * TRANSITION 不允许出现数字/日期/结论词。资格意图额外
 * 调用 EligibilityCoverageValidator，并与 verdict 冲突的句子整句剔除。</p>
 *
 * <p>所有段的正文在输出前统一做时间格式归一，禁止出现 ISO T / +08:00 写法。</p>
 *
 * <p>拒答规则：计入事实的段落（DOC/DB 或含数字/结论词的段落）被剔除比例达到 50% 时
 * 整体拒答；剔除后没有任何 DOC/DB 事实段也拒答；资格意图下未满足覆盖要求同样拒答。
 * 被剔除的段落不会进入回答、引用与 validSegments。</p>
 */
@Component
@RequiredArgsConstructor
public class OutputCitationGuard {

    /** 提取文本中连续数字的正则，用于核对模型数字能否在依据中找到。 */
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** 判定非 DOC/DB 段落是否在陈述事实（含数字或结论词），从而计入事实段剔除比例。 */
    private static final Pattern CONCLUSION = Pattern.compile(
            "(\\d|必须|不得|能报|不能报|可以报名|不可以报名|无法报名|截止|名额)"
    );
    /** TRANSITION 衔接语中禁止出现的结论类词，出现即视为事实陈述而被拒绝。 */
    private static final String[] TRANSITION_FORBIDDEN = {
            "必须", "不得", "能报", "不能报", "可以报名", "不可以报名", "截止", "名额"
    };
    /** 模型偶尔会复述事实键；在输出前替换成用户能理解的中文标签。 */
    private static final Map<String, String> USER_FACING_FIELD_LABELS = Map.ofEntries(
            Map.entry("min_team_size", "最少人数"),
            Map.entry("max_team_size", "最多人数"),
            Map.entry("register_deadline", "报名截止时间"),
            Map.entry("work_deadline", "作品截止时间"),
            Map.entry("review_start", "评审开始时间"),
            Map.entry("publish_start", "公示开始时间"),
            Map.entry("max_teams_per_teacher", "每位教师指导上限"),
            Map.entry("my_school_quota", "本校名额"),
            Map.entry("school_quota_max", "本校名额上限"),
            Map.entry("school_quota_used", "本校已用名额"),
            Map.entry("edition_status", "比赛状态"),
            Map.entry("materials", "材料要求"),
            Map.entry("tracks", "赛道"),
            Map.entry("can_register", "能否报名"),
            Map.entry("register_state", "报名状态"),
            Map.entry("blocking_reasons", "未满足条件"),
            Map.entry("school_verification_status", "学校认证状态"),
            Map.entry("cross_school_team_allowed", "是否允许跨校组队"),
            Map.entry("fact_keys", "平台信息"),
            Map.entry("chunk_ids", "规则依据"),
            Map.entry("chunk_id", "规则依据"),
            Map.entry("prompt_version", "规则说明"),
            Map.entry("trace_id", "查询记录"),
            Map.entry("conversation_id", "会话信息"),
            Map.entry("message_id", "消息记录"),
            Map.entry("tokens_in", "字数"),
            Map.entry("tokens_out", "字数"),
            Map.entry("model_first_token_ms", "响应耗时"),
            Map.entry("first_byte_ms", "响应耗时"),
            Map.entry("total_ms", "响应耗时"),
            Map.entry("answer_mode", "回答方式"),
            Map.entry("intent", "问题类型"),
            Map.entry("degrade_reason", "未完整回答的原因"),
            Map.entry("finish_reason", "回答结果")
    );
    /** 精确匹配内部字段名，避免误改普通英文或用户输入。 */
    private static final Pattern INTERNAL_FIELD_NAME = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:"
                    + String.join("|", USER_FACING_FIELD_LABELS.keySet().stream()
                    .sorted((left, right) -> Integer.compare(right.length(), left.length()))
                    .toList())
                    + ")(?![A-Za-z0-9_])"
    );
    /** 模型偶尔复述的技术短语统一改成普通用户能理解的平台说法。 */
    private static final Map<String, String> USER_FACING_PHRASES = Map.of(
            "数据库事实", "平台信息",
            "知识库片段", "平台规则",
            "检索结果", "平台规则",
            "后端资格结论", "系统核验结果",
            "模型输出", "回答内容"
    );

    /** 资格意图下的覆盖与冲突校验器，检查模型段落是否覆盖 verdict 关键事实并与结论冲突。 */
    private final EligibilityCoverageValidator coverageValidator;

    /**
     * 校验并重组模型输出段落，返回可直接下发的回答、引用与统计。
     *
     * <p>步骤：建立本轮 chunk_id 索引 → 资格意图先做覆盖/冲突校验并记录冲突段落下标 →
     * 逐段做时间归一、冲突判断与类型校验，非法段落剔除并统计 → 合法段落按类型拼接正文：
     * DOC 追加角标引用并按首次出现顺序分配 citation 序号，DB/TRANSITION 直接拼接 →
     * 依据事实段剔除比例、是否存在事实段、资格覆盖情况决定是否整体拒答。</p>
     *
     * @param segments          模型解析出的原始段落
     * @param chunks            本轮知识库检索片段，构成 DOC 引用的合法集合
     * @param facts             本轮数据库事实，构成 DB 段 fact_keys 的合法集合
     * @param verdict           后端生成的资格结论，非资格意图时可为 null
     * @param eligibilityIntent 是否为资格类问题
     * @return 校验后的回答文本、引用列表、合法段落与守卫统计
     */
    public GuardResult guard(
            List<ModelSegment> segments,
            List<RetrievedChunk> chunks,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            boolean eligibilityIntent
    ) {
        // 用 citationId 建立本轮候选片段索引，DOC 段只能引用这里的编号。
        Map<String, RetrievedChunk> chunkById = new LinkedHashMap<>();
        // 遍历本轮所有检索片段，按 citationId 放入索引表。
        for (RetrievedChunk chunk : chunks) {
            chunkById.put(chunk.citationId(), chunk);
        }
        // facts 允许为 null，统一归一为空 Map，后续 containsKey/取值逻辑无需判空。
        Map<String, Object> safeFacts = facts == null ? Map.of() : facts;

        // 仅资格意图执行覆盖校验：非资格意图视为默认覆盖，不产生冲突段落。
        EligibilityCoverageValidator.CoverageResult coverage = eligibilityIntent
                ? coverageValidator.validate(verdict, safeFacts, segments)
                : new EligibilityCoverageValidator.CoverageResult(true, List.of(), List.of());
        // 与 verdict 冲突的段落按原始下标记录，循环时整段剔除。
        Set<Integer> conflictIndexes = new HashSet<>(coverage.conflictingSegmentIndexes());
        // 资格意图必须同时具备 verdict 且通过覆盖校验，才认为资格结论被回答覆盖。
        boolean eligibilityCovered = !eligibilityIntent || (verdict != null && coverage.covered());

        // 保存最终通过的合法段落，供上层继续使用。
        List<ModelSegment> valid = new ArrayList<>();
        // 按首次出现顺序保存引用，key 是 chunk_id。
        Map<String, Citation> citations = new LinkedHashMap<>();
        // 逐段拼接最终回答正文。
        StringBuilder answer = new StringBuilder();
        // 统计通过校验的 DOC 段数量。
        int docCount = 0;
        // 统计通过校验的 DB 段数量。
        int dbCount = 0;
        // 统计通过校验的 TRANSITION 段数量。
        int transitionCount = 0;
        // 统计被剔除的段落总数。
        int dropped = 0;
        // 统计被剔除段落中属于事实段的数量，用于计算剔除比例。
        int droppedFacts = 0;
        // 统计全部事实段数量（无论是否被剔除）。
        int totalFacts = 0;
        // 统计因与 verdict 冲突而被剔除的段落数量。
        int conflictDropped = 0;

        // 按模型原始顺序逐段处理，保证回答顺序与模型输出一致。
        for (int index = 0; index < segments.size(); index++) {
            // 先做时间格式归一，后续所有校验与输出都基于归一后的段落。
            ModelSegment segment = normalizeTime(segments.get(index));
            // 事实段计数：用于计算剔除比例，决定是否整体拒答。
            boolean countsAsFact = countsAsFact(segment);
            // 如果是事实段，就把事实段总数加一。
            if (countsAsFact) {
                totalFacts++;
            }
            // 判断当前段是否在资格覆盖校验中被标记为与 verdict 冲突。
            boolean conflict = conflictIndexes.contains(index);
            // 冲突段直接剔除；非冲突段再按类型做引用、事实键、数字与名词校验。
            boolean validSegment = !conflict && isValidSegment(segment, chunkById, safeFacts);
            // 校验不通过时，记录剔除统计后跳过该段，不进入回答。
            if (!validSegment) {
                dropped++;
                if (conflict) {
                    conflictDropped++;
                }
                if (countsAsFact) {
                    droppedFacts++;
                }
                continue;
            }
            // 通过校验后，再把模型可能复述的内部字段名替换成用户能理解的中文。
            segment = userFacingSegment(segment);
            // 通过校验的段落加入合法段落列表。
            valid.add(segment);
            // 按段落类型分别拼接正文并统计数量。
            switch (segment.kind()) {
                case "DOC" -> {
                    docCount++;
                    // 每个被引用的 chunk 只分配一次引用序号，段尾按出现顺序追加 [n] 角标。
                    StringBuilder footnotes = new StringBuilder();
                    // 遍历本段引用的所有 chunk_id，逐个生成或复用引用序号。
                    for (String chunkId : segment.chunkIds()) {
                        // 从本轮索引里取出对应的检索片段，用于构造引用信息。
                        RetrievedChunk chunk = chunkById.get(chunkId);
                        // 同一个 chunk 只分配一次序号；首次出现时按当前引用数量 +1 生成 Citation。
                        Citation citation = citations.computeIfAbsent(chunkId, key ->
                                toCitation(citations.size() + 1, chunk));
                        // 在正文末尾拼上形如 [1][2] 的角标。
                        footnotes.append('[').append(citation.index()).append(']');
                    }
                    // 把 DOC 段正文连同角标一起追加到最终回答。
                    append(answer, segment.text() + footnotes);
                }
                case "DB" -> {
                    dbCount++;
                    // DB 段直接追加正文，不加角标（事实依据体现在 facts 字段里）。
                    append(answer, segment.text());
                }
                default -> {
                    transitionCount++;
                    // 其余（TRANSITION）段落也直接追加正文，仅起衔接作用。
                    append(answer, segment.text());
                }
            }
        }

        // 事实段被剔除一半及以上视为回答不可信，整体拒答。
        boolean refused = totalFacts > 0 && (double) droppedFacts / totalFacts >= 0.5d;
        // 纯衔接语、没有任何事实段的回答不能以 OK 返回。
        if (docCount == 0 && dbCount == 0) {
            refused = true;
        }
        // 资格意图下如果没满足覆盖要求（缺 verdict 或缺关键事实），同样整体拒答。
        if (eligibilityIntent && !eligibilityCovered) {
            refused = true;
        }
        // 汇总本次守卫的各项统计，随结果返回给上层记录 trace 和日志。
        GuardStats stats = new GuardStats(
                docCount,
                dbCount,
                transitionCount,
                dropped,
                totalFacts,
                refused,
                eligibilityCovered,
                coverage.missingFactKeys(),
                conflictDropped
        );
        // 返回裁剪后的回答文本、引用列表、合法段落和统计。
        return new GuardResult(
                answer.toString().trim(),
                new ArrayList<>(citations.values()),
                valid,
                stats
        );
    }

    /**
     * 清理面向用户的回答文本中的内部实现术语。
     *
     * <p>提示词已经要求模型不要输出字段名；这里再做一层确定性兜底，
     * 只替换已知下划线字段名和固定技术短语，不改动正常中文、用户问题和业务数字。</p>
     */
    private ModelSegment userFacingSegment(ModelSegment segment) {
        String text = segment.text();
        if (text == null || text.isBlank()) {
            return segment;
        }
        Matcher matcher = INTERNAL_FIELD_NAME.matcher(text);
        StringBuffer replaced = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(
                    replaced,
                    Matcher.quoteReplacement(
                            USER_FACING_FIELD_LABELS.getOrDefault(matcher.group(), "相关信息")
                    )
            );
        }
        matcher.appendTail(replaced);
        String normalized = replaced.toString();
        for (Map.Entry<String, String> entry : USER_FACING_PHRASES.entrySet()) {
            normalized = normalized.replace(entry.getKey(), entry.getValue());
        }
        if (normalized.equals(text)) {
            return segment;
        }
        return new ModelSegment(segment.kind(), normalized, segment.chunkIds(), segment.factKeys());
    }

    /** 将段内时间文本统一归一为平台展示格式（如“2027年1月15日 23:59”），避免出现 ISO T/+08:00。 */
    private ModelSegment normalizeTime(ModelSegment segment) {
        // 空段落原样返回，交由后续校验判定为非法。
        if (segment == null) {
            return null;
        }
        // 调用统一时间文本工具，把正文里的 ISO 时间写法转成中文展示格式。
        String normalized = UserTimeText.normalize(segment.text());
        // 归一后为空或与原文相同，说明不需要改写，直接复用原段落对象。
        if (normalized == null || normalized.equals(segment.text())) {
            return segment;
        }
        // 正文有变化时，用归一后的文本重建段落，保留原类型与引用字段。
        return new ModelSegment(segment.kind(), normalized, segment.chunkIds(), segment.factKeys());
    }

    /**
     * 按段落类型判断合法性：DOC 校验引用片段与数字来源；DB 要求 fact_keys 非空且全部
     * 存在于 facts，并校验数字与交付物名词有据；TRANSITION 不能含数字或结论词；
     * 未知类型或 null 段落一律判为非法。
     */
    private boolean isValidSegment(
            ModelSegment segment,
            Map<String, RetrievedChunk> chunkById,
            Map<String, Object> facts
    ) {
        // 空段落直接判为非法。
        if (segment == null) {
            return false;
        }
        // 按段落类型分派到不同的校验规则。
        return switch (segment.kind()) {
            // DOC 段校验引用编号是否合法、正文数字是否都能在引用片段里找到。
            case "DOC" -> isValidDocSegment(segment, chunkById);
            // DB 段要求 fact_keys 非空、每个键都在本轮 facts 中，且数字与交付物名词都有事实依据。
            case "DB" -> !segment.factKeys().isEmpty()
                    && segment.factKeys().stream().allMatch(facts::containsKey)
                    && numbersSupported(segment.text(), segment.factKeys(), facts)
                    && nounsSupported(segment.text(), segment.factKeys(), facts);
            // TRANSITION 段只允许纯衔接语，不能含数字或结论词。
            case "TRANSITION" -> isTransition(segment.text());
            // 未知类型一律判为非法。
            default -> false;
        };
    }

    /**
     * DOC 段不仅要求 chunk_id 来自本轮候选，还要求回答中的数字都能在被引用 chunk 原文中找到。
     */
    private boolean isValidDocSegment(ModelSegment segment, Map<String, RetrievedChunk> chunkById) {
        // 没有引用任何片段，或引用了本轮不存在的 chunk_id，都判为非法。
        if (segment.chunkIds().isEmpty() || !chunkById.keySet().containsAll(segment.chunkIds())) {
            return false;
        }
        // 提取正文里出现的所有数字，准备逐个核对来源。
        Set<String> required = numbersOf(segment.text());
        // 正文里没有数字时，只要引用编号合法就直接通过。
        if (required.isEmpty()) {
            return true;
        }
        // 拼接本段引用的所有片段原文，作为数字来源池。
        StringBuilder source = new StringBuilder();
        // 遍历引用的 chunk_id，把对应片段正文拼进来源池。
        for (String chunkId : segment.chunkIds()) {
            // 取出被引用的检索片段。
            RetrievedChunk chunk = chunkById.get(chunkId);
            // 片段存在且正文非空时才拼接，避免空指针。
            if (chunk != null && chunk.content() != null) {
                source.append(chunk.content()).append(' ');
            }
        }
        // 引用片段里出现的数字集合必须包含正文里的全部数字，否则视为无据。
        return numbersOf(source.toString()).containsAll(required);
    }

    /** 判断衔接语是否合法：非空、不含任何数字、不包含禁止的结论类词。 */
    private boolean isTransition(String text) {
        // 衔接语为空或全空白时判为非法。
        if (text == null || text.isBlank()) {
            return false;
        }
        // 只要正文里出现任意数字，就说明它在陈述事实，不能当衔接语。
        if (text.chars().anyMatch(Character::isDigit)) {
            return false;
        }
        // 逐个检查禁止的结论类词，命中任意一个就判为非法。
        for (String word : TRANSITION_FORBIDDEN) {
            if (text.contains(word)) {
                return false;
            }
        }
        // 既非空、无数字、也无结论词，才是合法的衔接语。
        return true;
    }

    /** 判断段落是否计入事实段：DOC/DB 恒计入，其他类型含数字或结论词时也计入。 */
    private boolean countsAsFact(ModelSegment segment) {
        // DOC 和 DB 段落本身就是事实段，直接计入。
        if ("DOC".equals(segment.kind()) || "DB".equals(segment.kind())) {
            return true;
        }
        // 其他类型段落只要正文含数字或结论词，也按事实陈述计入剔除比例。
        return CONCLUSION.matcher(segment.text() == null ? "" : segment.text()).find();
    }

    /** 校验段落中出现的每个数字（忽略前导零与千分位逗号）都能在所列事实值中找到。 */
    private boolean numbersSupported(String text, List<String> factKeys, Map<String, Object> facts) {
        // 提取正文里出现的全部数字。
        Set<String> required = numbersOf(text);
        // 正文没有数字时无需核对，直接通过。
        if (required.isEmpty()) {
            return true;
        }
        // 提取所引用事实值里出现的全部数字，作为允许出现的数字集合。
        Set<String> allowed = numbersOf(factValuesText(factKeys, facts));
        // 允许集合必须覆盖正文里的所有数字，否则判为无据。
        return allowed.containsAll(required);
    }

    /**
     * DB 段出现的交付物名词必须在被引用的事实值里出现，否则视为无据（G2 C02）。
     */
    private boolean nounsSupported(String text, List<String> factKeys, Map<String, Object> facts) {
        // 交付物名词规则返回的“无依据名词”为空，说明正文里的名词都能在事实值里找到。
        return DomainNounRule.unsupported(text, factValuesText(factKeys, facts)).isEmpty();
    }

    /** 把指定事实键对应的值拼接为文本，供数字与名词校验使用。 */
    private String factValuesText(List<String> factKeys, Map<String, Object> facts) {
        // 拼接所有被引用事实值，形成一段供比对的文本。
        StringBuilder builder = new StringBuilder();
        // 遍历每个事实键，取出对应值并加空格分隔。
        for (String key : factKeys) {
            builder.append(facts.get(key)).append(' ');
        }
        // 返回拼接后的事实值文本。
        return builder.toString();
    }

    /**
     * 提取文本中的全部数字集合：全角数字转半角、去掉千分位逗号、去除前导零，
     * 保持出现顺序并去重。
     */
    private Set<String> numbersOf(String text) {
        // 用有序集合保存数字，既保持出现顺序又自动去重。
        Set<String> values = new LinkedHashSet<>();
        // 文本为空时直接返回空集合。
        if (text == null) {
            return values;
        }
        // 先把全角数字转半角、去掉千分位逗号，统一数字格式。
        String normalized = normalizeDigits(text);
        // 用数字正则对归一后的文本做匹配。
        Matcher matcher = NUMBER.matcher(normalized);
        // 逐个取出匹配到的数字，去掉前导零后加入集合。
        while (matcher.find()) {
            values.add(stripLeadingZeros(matcher.group()));
        }
        // 返回去重后的数字集合。
        return values;
    }

    /** 将全角数字 ０-９ 转为半角并移除逗号，避免格式差异导致数字比对失败。 */
    private String normalizeDigits(String text) {
        // 按原文本长度预分配缓冲区，逐字符构造归一化结果。
        StringBuilder builder = new StringBuilder(text.length());
        // 遍历每个字符，分别处理全角数字和逗号。
        for (char ch : text.toCharArray()) {
            // 全角数字 ０-９ 转成对应的半角数字。
            if (ch >= '０' && ch <= '９') {
                builder.append((char) ('0' + (ch - '０')));
            // 千分位逗号直接丢弃，其他字符原样保留。
            } else if (ch != ',') {
                builder.append(ch);
            }
        }
        // 返回归一化后的文本。
        return builder.toString();
    }

    /** 去掉数字字符串的前导零；全为 0 时保留单个 "0"。 */
    private String stripLeadingZeros(String value) {
        // 用正则去掉开头连续的 0，但保留至少一个字符（避免 "000" 变成空串）。
        String trimmed = value.replaceFirst("^0+(?!$)", "");
        // 如果结果为空（理论上不会发生），兜底返回单个 "0"。
        return trimmed.isEmpty() ? "0" : trimmed;
    }

    /** 由检索片段构造引用对象，正文截取前 120 字符作为摘要。 */
    private Citation toCitation(int index, RetrievedChunk chunk) {
        // 片段正文为空时用空串代替，避免空指针。
        String content = chunk.content() == null ? "" : chunk.content();
        // 正文不超过 120 字就整段作为摘要，否则截断并加省略号。
        String snippet = content.length() <= 120 ? content : content.substring(0, 120) + "…";
        // 用引用序号和片段的元数据构造前端展示用的 Citation 对象。
        return new Citation(
                index,
                chunk.chunkKey(),
                chunk.title(),
                chunk.docVersion(),
                chunk.sectionPath(),
                chunk.pageNo(),
                snippet,
                chunk.effectiveFrom()
        );
    }

    /** 追加一段正文；非首段时先换行，段落间以单换行分隔。 */
    private void append(StringBuilder builder, String text) {
        // 如果前面已经有内容，先补一个换行符，让段落之间单独成行。
        if (builder.length() > 0) {
            builder.append('\n');
        }
        // 追加当前段落正文。
        builder.append(text);
    }
}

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
 */
@Component
@RequiredArgsConstructor
public class OutputCitationGuard {

    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern CONCLUSION = Pattern.compile(
            "(\\d|必须|不得|能报|不能报|可以报名|不可以报名|无法报名|截止|名额)"
    );
    private static final String[] TRANSITION_FORBIDDEN = {
            "必须", "不得", "能报", "不能报", "可以报名", "不可以报名", "截止", "名额"
    };

    private final EligibilityCoverageValidator coverageValidator;

    public GuardResult guard(
            List<ModelSegment> segments,
            List<RetrievedChunk> chunks,
            Map<String, Object> facts,
            EligibilityVerdict verdict,
            boolean eligibilityIntent
    ) {
        Map<String, RetrievedChunk> chunkById = new LinkedHashMap<>();
        for (RetrievedChunk chunk : chunks) {
            chunkById.put(chunk.citationId(), chunk);
        }
        Map<String, Object> safeFacts = facts == null ? Map.of() : facts;

        EligibilityCoverageValidator.CoverageResult coverage = eligibilityIntent
                ? coverageValidator.validate(verdict, safeFacts, segments)
                : new EligibilityCoverageValidator.CoverageResult(true, List.of(), List.of());
        Set<Integer> conflictIndexes = new HashSet<>(coverage.conflictingSegmentIndexes());
        boolean eligibilityCovered = !eligibilityIntent || (verdict != null && coverage.covered());

        List<ModelSegment> valid = new ArrayList<>();
        Map<String, Citation> citations = new LinkedHashMap<>();
        StringBuilder answer = new StringBuilder();
        int docCount = 0;
        int dbCount = 0;
        int transitionCount = 0;
        int dropped = 0;
        int droppedFacts = 0;
        int totalFacts = 0;
        int conflictDropped = 0;

        for (int index = 0; index < segments.size(); index++) {
            ModelSegment segment = normalizeTime(segments.get(index));
            boolean countsAsFact = countsAsFact(segment);
            if (countsAsFact) {
                totalFacts++;
            }
            boolean conflict = conflictIndexes.contains(index);
            boolean validSegment = !conflict && isValidSegment(segment, chunkById, safeFacts);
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
            valid.add(segment);
            switch (segment.kind()) {
                case "DOC" -> {
                    docCount++;
                    StringBuilder footnotes = new StringBuilder();
                    for (String chunkId : segment.chunkIds()) {
                        RetrievedChunk chunk = chunkById.get(chunkId);
                        Citation citation = citations.computeIfAbsent(chunkId, key ->
                                toCitation(citations.size() + 1, chunk));
                        footnotes.append('[').append(citation.index()).append(']');
                    }
                    append(answer, segment.text() + footnotes);
                }
                case "DB" -> {
                    dbCount++;
                    append(answer, segment.text());
                }
                default -> {
                    transitionCount++;
                    append(answer, segment.text());
                }
            }
        }

        boolean refused = totalFacts > 0 && (double) droppedFacts / totalFacts >= 0.5d;
        // 纯衔接语、没有任何事实段的回答不能以 OK 返回。
        if (docCount == 0 && dbCount == 0) {
            refused = true;
        }
        if (eligibilityIntent && !eligibilityCovered) {
            refused = true;
        }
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
        return new GuardResult(
                answer.toString().trim(),
                new ArrayList<>(citations.values()),
                valid,
                stats
        );
    }

    private ModelSegment normalizeTime(ModelSegment segment) {
        if (segment == null) {
            return null;
        }
        String normalized = UserTimeText.normalize(segment.text());
        if (normalized == null || normalized.equals(segment.text())) {
            return segment;
        }
        return new ModelSegment(segment.kind(), normalized, segment.chunkIds(), segment.factKeys());
    }

    private boolean isValidSegment(
            ModelSegment segment,
            Map<String, RetrievedChunk> chunkById,
            Map<String, Object> facts
    ) {
        if (segment == null) {
            return false;
        }
        return switch (segment.kind()) {
            case "DOC" -> isValidDocSegment(segment, chunkById);
            case "DB" -> !segment.factKeys().isEmpty()
                    && segment.factKeys().stream().allMatch(facts::containsKey)
                    && numbersSupported(segment.text(), segment.factKeys(), facts)
                    && nounsSupported(segment.text(), segment.factKeys(), facts);
            case "TRANSITION" -> isTransition(segment.text());
            default -> false;
        };
    }

    /**
     * DOC 段不仅要求 chunk_id 来自本轮候选，还要求回答中的数字都能在被引用 chunk 原文中找到。
     */
    private boolean isValidDocSegment(ModelSegment segment, Map<String, RetrievedChunk> chunkById) {
        if (segment.chunkIds().isEmpty() || !chunkById.keySet().containsAll(segment.chunkIds())) {
            return false;
        }
        Set<String> required = numbersOf(segment.text());
        if (required.isEmpty()) {
            return true;
        }
        StringBuilder source = new StringBuilder();
        for (String chunkId : segment.chunkIds()) {
            RetrievedChunk chunk = chunkById.get(chunkId);
            if (chunk != null && chunk.content() != null) {
                source.append(chunk.content()).append(' ');
            }
        }
        return numbersOf(source.toString()).containsAll(required);
    }

    private boolean isTransition(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (text.chars().anyMatch(Character::isDigit)) {
            return false;
        }
        for (String word : TRANSITION_FORBIDDEN) {
            if (text.contains(word)) {
                return false;
            }
        }
        return true;
    }

    private boolean countsAsFact(ModelSegment segment) {
        if ("DOC".equals(segment.kind()) || "DB".equals(segment.kind())) {
            return true;
        }
        return CONCLUSION.matcher(segment.text() == null ? "" : segment.text()).find();
    }

    private boolean numbersSupported(String text, List<String> factKeys, Map<String, Object> facts) {
        Set<String> required = numbersOf(text);
        if (required.isEmpty()) {
            return true;
        }
        Set<String> allowed = numbersOf(factValuesText(factKeys, facts));
        return allowed.containsAll(required);
    }

    /**
     * DB 段出现的交付物名词必须在被引用的事实值里出现，否则视为无据（G2 C02）。
     */
    private boolean nounsSupported(String text, List<String> factKeys, Map<String, Object> facts) {
        return DomainNounRule.unsupported(text, factValuesText(factKeys, facts)).isEmpty();
    }

    private String factValuesText(List<String> factKeys, Map<String, Object> facts) {
        StringBuilder builder = new StringBuilder();
        for (String key : factKeys) {
            builder.append(facts.get(key)).append(' ');
        }
        return builder.toString();
    }

    private Set<String> numbersOf(String text) {
        Set<String> values = new LinkedHashSet<>();
        if (text == null) {
            return values;
        }
        String normalized = normalizeDigits(text);
        Matcher matcher = NUMBER.matcher(normalized);
        while (matcher.find()) {
            values.add(stripLeadingZeros(matcher.group()));
        }
        return values;
    }

    private String normalizeDigits(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (char ch : text.toCharArray()) {
            if (ch >= '０' && ch <= '９') {
                builder.append((char) ('0' + (ch - '０')));
            } else if (ch != ',') {
                builder.append(ch);
            }
        }
        return builder.toString();
    }

    private String stripLeadingZeros(String value) {
        String trimmed = value.replaceFirst("^0+(?!$)", "");
        return trimmed.isEmpty() ? "0" : trimmed;
    }

    private Citation toCitation(int index, RetrievedChunk chunk) {
        String content = chunk.content() == null ? "" : chunk.content();
        String snippet = content.length() <= 120 ? content : content.substring(0, 120) + "…";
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

    private void append(StringBuilder builder, String text) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(text);
    }
}

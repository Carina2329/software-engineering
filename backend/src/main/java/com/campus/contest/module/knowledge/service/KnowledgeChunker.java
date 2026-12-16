package com.campus.contest.module.knowledge.service;

import com.campus.contest.module.knowledge.model.KnowledgeChunkDraft;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MD/TXT 规则文档切片器。
 *
 * <p>v1 只处理 Markdown 与纯文本：按标题/条文边界累计，目标块大小 300-500 字，
 * 相邻块保留 8-10% 重叠；表格、清单等行不拆断。PDF/DOCX 解析在 Phase 2。</p>
 */
@Component
public class KnowledgeChunker {

    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+(.+)$");
    private static final Pattern ARTICLE = Pattern.compile("^(第[一二三四五六七八九十百0-9]+[章节条].*)$");

    public List<KnowledgeChunkDraft> chunk(String rawText, int configuredMaxChars, int configuredOverlap) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("文档内容为空");
        }
        int maxChars = Math.max(200, configuredMaxChars);
        int overlap = Math.max(0, Math.min(configuredOverlap, maxChars / 4));
        String normalized = rawText.replace("\r\n", "\n").replace('\r', '\n').trim();
        String[] lines = normalized.split("\n", -1);

        List<KnowledgeChunkDraft> drafts = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        int chunkNo = 1;
        String lastSection = "";

        for (String originalLine : lines) {
            String line = originalLine.stripTrailing();
            String heading = headingOf(line);
            if (heading != null) {
                if (!buffer.isEmpty()) {
                    chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
                }
                updateHeadingPath(headings, heading);
                lastSection = String.join(" / ", headings);
            }
            if (line.isEmpty() && buffer.isEmpty()) {
                continue;
            }
            if (line.length() > maxChars) {
                if (!buffer.isEmpty()) {
                    chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
                }
                for (int start = 0; start < line.length(); start += Math.max(1, maxChars - overlap)) {
                    int end = Math.min(line.length(), start + maxChars);
                    String piece = line.substring(start, end).trim();
                    if (!piece.isEmpty()) {
                        drafts.add(new KnowledgeChunkDraft(
                                chunkNo++,
                                blankToNull(lastSection),
                                null,
                                piece,
                                estimateTokens(piece)
                        ));
                    }
                    if (end >= line.length()) {
                        break;
                    }
                }
                continue;
            }
            if (buffer.length() + line.length() + 1 > maxChars && !buffer.isEmpty()) {
                chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
            }
            if (!buffer.isEmpty()) {
                buffer.append('\n');
            }
            buffer.append(line);
        }
        if (!buffer.isEmpty()) {
            flush(drafts, buffer, lastSection, chunkNo, overlap);
        }
        return drafts;
    }

    private int flush(
            List<KnowledgeChunkDraft> drafts,
            StringBuilder buffer,
            String sectionPath,
            int chunkNo,
            int overlap
    ) {
        String content = buffer.toString().trim();
        buffer.setLength(0);
        if (content.isEmpty()) {
            return chunkNo;
        }
        drafts.add(new KnowledgeChunkDraft(
                chunkNo++,
                blankToNull(sectionPath),
                null,
                content,
                estimateTokens(content)
        ));
        if (overlap > 0 && content.length() > overlap) {
            buffer.append(content.substring(content.length() - overlap));
        }
        return chunkNo;
    }

    private void updateHeadingPath(List<String> headings, String heading) {
        if (heading.startsWith("第")) {
            headings.clear();
            headings.add(heading);
            return;
        }
        int level = headingLevel(heading);
        while (headings.size() >= level) {
            headings.remove(headings.size() - 1);
        }
        headings.add(stripHeadingMarker(heading));
    }

    private String headingOf(String line) {
        Matcher markdown = HEADING.matcher(line);
        if (markdown.matches()) {
            return line;
        }
        Matcher article = ARTICLE.matcher(line);
        if (article.matches() && line.length() <= 80) {
            return line;
        }
        return null;
    }

    private int headingLevel(String heading) {
        int level = 0;
        while (level < heading.length() && heading.charAt(level) == '#') {
            level++;
        }
        return Math.max(1, Math.min(level, 6));
    }

    private String stripHeadingMarker(String heading) {
        return heading.replaceFirst("^#{1,6}\\s+", "").trim();
    }

    private static int estimateTokens(String content) {
        return Math.max(1, (int) Math.ceil(content.length() * 0.8));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}

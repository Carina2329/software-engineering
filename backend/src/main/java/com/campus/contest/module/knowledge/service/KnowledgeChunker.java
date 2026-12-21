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

    /** Markdown 标题行：1～6 个 # 加空白后跟标题文本。 */
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+(.+)$");
    /** 条文标题行：以“第X章/节/条”开头的中文章节标识。 */
    private static final Pattern ARTICLE = Pattern.compile("^(第[一二三四五六七八九十百0-9]+[章节条].*)$");

    /**
     * 将原始文本切分为带章节路径的切片草稿列表。
     *
     * <p>步骤：统一换行并去除首尾空白 → 按标题/条文边界维护章节路径 →
     * 逐行累计到缓冲区，遇到标题或超过上限时刷出 → 超长行按固定步长硬切 →
     * 相邻块之间保留 overlap 字符重叠。空白文档抛出 {@link IllegalArgumentException}。</p>
     *
     * @param rawText            原始文档文本
     * @param configuredMaxChars 配置的单块最大字符数，内部下限为 200
     * @param configuredOverlap  配置的相邻块重叠字符数，上限为 maxChars/4
     * @return 按顺序编号的切片草稿列表
     */
    public List<KnowledgeChunkDraft> chunk(String rawText, int configuredMaxChars, int configuredOverlap) {
        // 原文为 null 或全是空白时无法切片，直接按参数错误处理。
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("文档内容为空");
        }
        // 块上限下限 200 字，防止配置过小导致切片过碎；重叠不超过上限的四分之一。
        int maxChars = Math.max(200, configuredMaxChars);
        // 重叠字符数限制在 0 到 maxChars/4 之间，避免重叠过大导致内容重复过多。
        int overlap = Math.max(0, Math.min(configuredOverlap, maxChars / 4));
        // 统一换行符并保留空行切分结果（limit=-1 避免尾部空行被丢弃）。
        String normalized = rawText.replace("\r\n", "\n").replace('\r', '\n').trim();
        // 按换行符拆成行数组，limit=-1 保留末尾空行，方便逐行累计。
        String[] lines = normalized.split("\n", -1);

        // 用于收集最终生成的切片草稿。
        List<KnowledgeChunkDraft> drafts = new ArrayList<>();
        // headings 保存当前标题栈，lastSection 为拼接后的章节路径。
        List<String> headings = new ArrayList<>();
        // 当前正在累计文本的缓冲区，满上限或遇到章节边界时刷出。
        StringBuilder buffer = new StringBuilder();
        // 下一个要生成的切片序号，从 1 开始递增。
        int chunkNo = 1;
        // 当前所属章节路径字符串，初始为空表示还没有遇到标题。
        String lastSection = "";

        // 逐行累计：遇到标题/条文先刷出当前块，保证章节边界不被跨块合并。
        for (String originalLine : lines) {
            // 去掉行尾空白，避免多余空格影响长度统计和正文内容。
            String line = originalLine.stripTrailing();
            // 判断这一行是不是标题或条文；是则返回原行，否则返回 null。
            String heading = headingOf(line);
            // 命中标题或条文行时，需要先结束上一段内容并更新章节路径。
            if (heading != null) {
                // 先刷出旧章节的缓冲内容，再更新标题栈，新标题归属后续内容。
                if (!buffer.isEmpty()) {
                    chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
                }
                // 按标题层级更新标题栈，供后续切片记录新的章节路径。
                updateHeadingPath(headings, heading);
                // 把标题栈用 " / " 拼成可读的章节路径，后续切片都使用这个路径。
                lastSection = String.join(" / ", headings);
            }
            // 块开头的空行直接跳过，避免生成无意义空白块。
            if (line.isEmpty() && buffer.isEmpty()) {
                continue;
            }
            // 单行长度超过块上限时不能直接塞入缓冲区，需要单独硬切处理。
            if (line.length() > maxChars) {
                // 超长行单独处理：先刷出已有缓冲，再按步长（maxChars - overlap）硬切并保留重叠。
                if (!buffer.isEmpty()) {
                    chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
                }
                // 以 maxChars - overlap 为步长滑动切分超长行，相邻片段保留重叠。
                for (int start = 0; start < line.length(); start += Math.max(1, maxChars - overlap)) {
                    // 计算当前片段结束下标，最多取 maxChars 个字符且不超过行尾。
                    int end = Math.min(line.length(), start + maxChars);
                    // 截取片段并去掉首尾空白。
                    String piece = line.substring(start, end).trim();
                    // 片段非空才生成切片，避免产生空白切片。
                    if (!piece.isEmpty()) {
                        // 用当前序号生成切片草稿：章节路径为空时记 null，token 数按字符数估算。
                        drafts.add(new KnowledgeChunkDraft(
                                chunkNo++,
                                blankToNull(lastSection),
                                null,
                                piece,
                                estimateTokens(piece)
                        ));
                    }
                    // 已经切到行尾就结束循环，避免再切出一段重复的重叠尾巴。
                    if (end >= line.length()) {
                        break;
                    }
                }
                // 超长行已处理完，跳过本行后续的常规缓冲逻辑。
                continue;
            }
            // 追加当前行会超过块上限时，先刷出当前块；+1 为换行符预留长度。
            if (buffer.length() + line.length() + 1 > maxChars && !buffer.isEmpty()) {
                chunkNo = flush(drafts, buffer, lastSection, chunkNo, overlap);
            }
            // 缓冲区已有内容时先补一个换行符，保持原始分行结构。
            if (!buffer.isEmpty()) {
                buffer.append('\n');
            }
            // 把当前行追加进缓冲区，等待达到上限或遇到标题时刷出。
            buffer.append(line);
        }
        // 收尾刷出缓冲区中剩余内容。
        if (!buffer.isEmpty()) {
            flush(drafts, buffer, lastSection, chunkNo, overlap);
        }
        // 返回按顺序编号的切片草稿列表。
        return drafts;
    }

    /**
     * 把当前缓冲区内容输出为一个切片，并按 overlap 回填下一块的起始内容。
     *
     * <p>空内容直接丢弃并返回原 chunkNo；重叠仅在 overlap>0 且内容长度大于 overlap 时生效。</p>
     */
    private int flush(
            List<KnowledgeChunkDraft> drafts,
            StringBuilder buffer,
            String sectionPath,
            int chunkNo,
            int overlap
    ) {
        // 取出缓冲区文本并去掉首尾空白，作为这一块的实际内容。
        String content = buffer.toString().trim();
        // 立即清空缓冲区，方便后面回填重叠内容或累计下一块。
        buffer.setLength(0);
        // 内容为空时不生成切片，直接返回原序号。
        if (content.isEmpty()) {
            return chunkNo;
        }
        // 用当前序号和章节路径生成切片草稿；章节路径为空白时转成 null。
        drafts.add(new KnowledgeChunkDraft(
                chunkNo++,
                blankToNull(sectionPath),
                null,
                content,
                estimateTokens(content)
        ));
        // 取当前块末尾 overlap 个字符写入缓冲区，作为下一块的开头形成重叠。
        if (overlap > 0 && content.length() > overlap) {
            // 截取当前块最后 overlap 个字符，回填到缓冲区形成上下文重叠。
            buffer.append(content.substring(content.length() - overlap));
        }
        // 返回递增后的切片序号，供下一块继续编号。
        return chunkNo;
    }

    /**
     * 维护当前标题路径栈。
     *
     * <p>“第X章/节/条”类条文标题会重置整个路径；Markdown 标题按 # 数量确定层级，
     * 先弹出同级及更深层级的旧标题，再追加当前标题文本。</p>
     */
    private void updateHeadingPath(List<String> headings, String heading) {
        // 以“第”开头的条文标题表示进入新的章节体系。
        if (heading.startsWith("第")) {
            // 清空之前的标题栈，避免旧章节路径残留。
            headings.clear();
            // 把当前条文标题作为新章节路径的第一项。
            headings.add(heading);
            return;
        }
        // 计算 Markdown 标题的层级（# 的数量，限制在 1~6）。
        int level = headingLevel(heading);
        // 弹出同级及更深层的旧标题，保证路径层级与当前标题匹配。
        while (headings.size() >= level) {
            // 每次从栈顶移除一个旧标题，直到栈深度小于当前层级。
            headings.remove(headings.size() - 1);
        }
        // 去掉标题前的 # 标记，把纯标题文本压入标题栈。
        headings.add(stripHeadingMarker(heading));
    }

    /**
     * 判断一行是否为标题：Markdown 标题，或长度不超过 80 的“第X章/节/条”条文行。
     */
    private String headingOf(String line) {
        // 先用 Markdown 标题正则匹配当前行。
        Matcher markdown = HEADING.matcher(line);
        // 匹配成功说明是 # 开头的 Markdown 标题，直接返回原行。
        if (markdown.matches()) {
            return line;
        }
        // 再用中文条文标题正则匹配当前行。
        Matcher article = ARTICLE.matcher(line);
        // 匹配条文格式且长度不超过 80 才认定为标题，避免长正文被误判。
        if (article.matches() && line.length() <= 80) {
            return line;
        }
        // 两种规则都不满足时返回 null，表示这是普通正文行。
        return null;
    }

    /** 统计 Markdown 标题的 # 数量作为层级，并限制在 1～6。 */
    private int headingLevel(String heading) {
        // 计数变量，统计行首连续 # 的数量。
        int level = 0;
        // 从左往右逐字符检查，遇到非 # 字符或到达行尾就停止。
        while (level < heading.length() && heading.charAt(level) == '#') {
            // 当前位置是 #，标题层级加一。
            level++;
        }
        // 把层级限制在 1~6 之间，防止异常输入产生越界层级。
        return Math.max(1, Math.min(level, 6));
    }

    /** 去掉 Markdown 标题前的 # 标记与空白，只保留标题文本。 */
    private String stripHeadingMarker(String heading) {
        // 用正则去掉行首 1~6 个 # 及其后的空白，再去除首尾空白，只保留标题文本。
        return heading.replaceFirst("^#{1,6}\\s+", "").trim();
    }

    /** 按字符数 0.8 的粗略比例估算 token 数，至少为 1。 */
    private static int estimateTokens(String content) {
        // 按字符数乘 0.8 向上取整粗略估算 token 数，至少返回 1。
        return Math.max(1, (int) Math.ceil(content.length() * 0.8));
    }

    /** 空白字符串归一化为 null。 */
    private static String blankToNull(String value) {
        // 值为 null 或空白字符串时归一化为 null，否则原样返回。
        return value == null || value.isBlank() ? null : value;
    }
}

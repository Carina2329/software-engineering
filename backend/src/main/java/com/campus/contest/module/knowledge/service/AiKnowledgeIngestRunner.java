package com.campus.contest.module.knowledge.service;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.knowledge.enums.KnowledgeScopeType;
import com.campus.contest.module.knowledge.model.KnowledgeIngestCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * v1 离线知识库入库命令。
 *
 * <p>只有设置 AI_KB_INGEST_ENABLED=true 且提供 AI_KB_INGEST_DIR 时才执行；
 * 不开放 HTTP 管理接口。若设置 AI_KB_INGEST_EDITION_ID，则文档范围记为
 * EDITION，否则为 GLOBAL。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiKnowledgeIngestRunner implements ApplicationRunner {

    /** 查找 Markdown 一级标题时最多扫描的行数，避免异常大文件拖慢启动。 */
    private static final int MAX_TITLE_SCAN_LINES = 64;

    /** AI 模块配置，读取知识库入库开关、扫描目录与可选届次 ID。 */
    private final AiProperties properties;
    /** 知识库入库服务，负责切片、向量化、索引写入与发布。 */
    private final KnowledgeIngestService ingestService;

    /**
     * 应用启动后执行一次离线知识库入库。
     *
     * <p>未开启入库开关或未配置目录时直接跳过；目录不存在只记录告警。
     * 只扫描目录下扩展名为 .md/.txt 的普通文件，按文件名排序后逐个入库并立即发布。
     * 单个文件失败只记录告警，不中断其余文件；目录扫描异常也只记录告警。</p>
     */
    @Override
    public void run(ApplicationArguments args) {
        // 没有开启入库开关，或者没有配置扫描目录时，启动阶段直接跳过离线入库。
        if (!properties.isIngestEnabled() || !StringUtils.hasText(properties.getIngestDir())) {
            // 不满足执行条件，结束本次启动任务。
            return;
        }
        // 把配置中的目录路径字符串转换成文件系统 Path，方便后续遍历文件。
        Path directory = Path.of(properties.getIngestDir());
        // 路径不存在或不是目录时只记录告警，不影响应用正常启动。
        if (!Files.isDirectory(directory)) {
            // 提示目录未找到，并结束本次入库。
            log.warn("AI knowledge ingest skipped: directory not found");
            return;
        }
        // 解析配置中可选的届次 ID；为空或不是合法数字时返回 null，表示按全局范围入库。
        Long editionId = parseLong(properties.getIngestEditionId());
        // 打开目录文件流，try-with-resources 保证遍历结束后自动关闭底层目录句柄。
        try (var stream = Files.list(directory)) {
            // 从目录流中筛选、排序出本次需要入库的文件路径列表。
            List<Path> files = stream
                    // 只保留普通文件，跳过子目录等非文件条目。
                    .filter(Files::isRegularFile)
                    // v1 只处理 Markdown 与纯文本，其他类型文件忽略。
                    .filter(path -> {
                        // 取文件名并统一转成小写，做到不区分大小写地判断扩展名。
                        String name = path.getFileName().toString().toLowerCase();
                        // 扩展名为 .md 或 .txt 才保留。
                        return name.endsWith(".md") || name.endsWith(".txt");
                    })
                    // 按文件名字典序排序，保证每次启动的入库顺序稳定可预期。
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    // 把流收集成不可变列表，供下面的 for 循环逐个处理。
                    .toList();
            // 逐个文件执行入库。
            for (Path file : files) {
                try {
                    // 指定了届次 ID 时按 EDITION 范围入库，否则归为 GLOBAL 范围。
                    String scopeType = editionId == null
                            ? KnowledgeScopeType.GLOBAL.name()
                            : KnowledgeScopeType.EDITION.name();
                    // 全局范围的 scopeId 固定记为 "0"，届次范围则使用届次 ID 的字符串形式。
                    String scopeId = editionId == null ? "0" : String.valueOf(editionId);
                    // 中文一级标题作为引用卡片标题；没有一级标题时由入库服务回退为文件名。
                    String title = documentTitle(file);
                    // 构造入库命令：省份、竞赛、学校、生效时间留空，上传人记为 0，并要求入库后立即发布。
                    ingestService.ingest(new KnowledgeIngestCommand(
                            // 待入库的本地文件路径。
                            file,
                            // 优先使用 Markdown 一级标题，避免把英文文件名直接展示给用户。
                            title,
                            // 前面计算好的范围类型（GLOBAL 或 EDITION）。
                            scopeType,
                            // 前面计算好的范围标识。
                            scopeId,
                            // 省份编码留空，本次只按全局或届次范围入库。
                            null,
                            // 竞赛 ID 留空，不限定具体竞赛。
                            null,
                            // 届次 ID：全局范围时为 null，届次范围时为配置解析出的值。
                            editionId,
                            // 学校 ID 留空，不限定具体学校。
                            null,
                            // 上传人用户 ID 记为 0，表示离线命令没有真实登录用户。
                            0L,
                            // 生效开始时间留空，表示立即生效。
                            null,
                            // 生效结束时间留空，表示长期有效。
                            null,
                            // true 表示入库成功后立刻发布到线上别名。
                            true
                    ));
                    // 当前文件入库并发布成功，记录文件名便于确认处理结果。
                    log.info("AI knowledge ingest finished: {}", file.getFileName());
                } catch (Exception exception) {
                    // 单个文件失败只告警，继续处理下一个文件。
                    log.warn("AI knowledge ingest failed: file={} reason={}",
                            file.getFileName(), exception.getMessage());
                }
            }
        } catch (Exception exception) {
            // 目录扫描本身失败（例如权限不足或 IO 错误）时只告警，不中断应用启动。
            log.warn("AI knowledge ingest directory scan failed: {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * 优先读取 Markdown 的一级标题作为知识文档标题。
     *
     * <p>普通文本、没有一级标题的 Markdown，以及读取失败时，回退为去掉扩展名的文件名，
     * 保持原有入库行为。该方法只读取文档头部有限行，不扫描正文。</p>
     */
    static String documentTitle(Path file) {
        if (file != null) {
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                for (int lineNo = 0; lineNo < MAX_TITLE_SCAN_LINES; lineNo++) {
                    String line = reader.readLine();
                    if (line == null) {
                        break;
                    }
                    String normalized = line.replace("\uFEFF", "").strip();
                    if (normalized.startsWith("# ")) {
                        String title = normalized.substring(2).strip();
                        if (!title.isEmpty()) {
                            return title;
                        }
                    }
                }
            } catch (IOException ignored) {
                // 读取失败时继续使用文件名兜底，不影响应用启动。
            }
        }
        return fallbackTitle(file);
    }

    /** 取文件名去掉最后一个扩展名，作为一级标题缺失时的稳定回退。 */
    private static String fallbackTitle(Path file) {
        String name = file == null || file.getFileName() == null
                ? ""
                : file.getFileName().toString();
        int index = name.lastIndexOf('.');
        return index <= 0 ? name : name.substring(0, index);
    }

    /**
     * 将配置中的届次 ID 解析为 Long。
     *
     * <p>空值或非法数字都返回 null，表示未指定届次，按 GLOBAL 范围入库。</p>
     */
    private static Long parseLong(String value) {
        // 配置值为空或全是空白时，视为没有指定届次。
        if (!StringUtils.hasText(value)) {
            // 返回 null，调用方会按 GLOBAL 范围入库。
            return null;
        }
        try {
            // 去掉首尾空白后解析为 Long 类型的届次 ID。
            return Long.valueOf(value.trim());
        } catch (NumberFormatException exception) {
            // 配置值不是合法数字时也按未指定处理，返回 null 而不是让启动失败。
            return null;
        }
    }
}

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

    private final AiProperties properties;
    private final KnowledgeIngestService ingestService;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isIngestEnabled() || !StringUtils.hasText(properties.getIngestDir())) {
            return;
        }
        Path directory = Path.of(properties.getIngestDir());
        if (!Files.isDirectory(directory)) {
            log.warn("AI knowledge ingest skipped: directory not found");
            return;
        }
        Long editionId = parseLong(properties.getIngestEditionId());
        try (var stream = Files.list(directory)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".md") || name.endsWith(".txt");
                    })
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path file : files) {
                try {
                    String scopeType = editionId == null
                            ? KnowledgeScopeType.GLOBAL.name()
                            : KnowledgeScopeType.EDITION.name();
                    String scopeId = editionId == null ? "0" : String.valueOf(editionId);
                    ingestService.ingest(new KnowledgeIngestCommand(
                            file,
                            null,
                            scopeType,
                            scopeId,
                            null,
                            null,
                            editionId,
                            null,
                            0L,
                            null,
                            null,
                            true
                    ));
                    log.info("AI knowledge ingest finished: {}", file.getFileName());
                } catch (Exception exception) {
                    log.warn("AI knowledge ingest failed: file={} reason={}",
                            file.getFileName(), exception.getMessage());
                }
            }
        } catch (Exception exception) {
            log.warn("AI knowledge ingest directory scan failed: {}", exception.getClass().getSimpleName());
        }
    }

    private static Long parseLong(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}

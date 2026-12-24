package com.campus.contest.module.knowledge.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AiKnowledgeIngestRunnerTest {

    @TempDir
    Path tempDir;

    @Test
    void usesChineseMarkdownHeadingAsDocumentTitle() throws Exception {
        Path file = tempDir.resolve("01-registration-rules.md");
        Files.writeString(file, """
                # 竞赛报名与审核规则

                ## 报名时间
                正文内容。
                """);

        assertThat(AiKnowledgeIngestRunner.documentTitle(file))
                .isEqualTo("竞赛报名与审核规则");
    }

    @Test
    void fallsBackToFileNameWhenMarkdownHasNoHeading() throws Exception {
        Path file = tempDir.resolve("说明文档.md");
        Files.writeString(file, "没有一级标题的说明内容。");

        assertThat(AiKnowledgeIngestRunner.documentTitle(file))
                .isEqualTo("说明文档");
    }

    @Test
    void fallsBackToFileNameForPlainText() throws Exception {
        Path file = tempDir.resolve("rules.txt");
        Files.writeString(file, "普通文本规则");

        assertThat(AiKnowledgeIngestRunner.documentTitle(file))
                .isEqualTo("rules");
    }
}

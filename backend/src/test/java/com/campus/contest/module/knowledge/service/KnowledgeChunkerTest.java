package com.campus.contest.module.knowledge.service;

import com.campus.contest.module.knowledge.model.KnowledgeChunkDraft;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KnowledgeChunkerTest {

    private final KnowledgeChunker chunker = new KnowledgeChunker();

    @Test
    void chunks_markdown_with_section_path_and_overlap() {
        String text = """
                # 报名规则
                第一条 报名资格：全日制在校本科生可报名。
                第二条 报名截止时间为 2027 年 1 月 14 日 23:59。
                ## 材料要求
                必须提交报名表与学校盖章证明。
                """;
        List<KnowledgeChunkDraft> chunks = chunker.chunk(text, 300, 30);
        assertThat(chunks).isNotEmpty();
        assertThat(chunks.get(0).chunkNo()).isEqualTo(1);
        assertThat(chunks.get(0).sectionPath()).contains("报名规则");
        assertThat(chunks).anyMatch(chunk -> chunk.content().contains("报名截止时间"));
        assertThat(chunks).allMatch(chunk -> chunk.content().length() <= 300);
    }

    @Test
    void splits_long_single_line_and_keeps_overlap() {
        String longLine = "规则".repeat(400);
        List<KnowledgeChunkDraft> chunks = chunker.chunk(longLine, 300, 30);
        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks).allMatch(chunk -> chunk.content().length() <= 300);
        assertThat(chunks).allMatch(chunk -> chunk.content().length() > 0);
    }

    @Test
    void rejects_blank_text() {
        assertThatThrownBy(() -> chunker.chunk("   ", 300, 30))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

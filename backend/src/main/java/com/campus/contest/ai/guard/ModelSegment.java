package com.campus.contest.ai.guard;

import java.util.List;

/**
 * 模型输出的结构化 segment。
 *
 * <p>kind: DOC（知识库 chunk）、DB（工具事实）、TRANSITION（过渡句）。</p>
 */
public record ModelSegment(
        String kind,
        String text,
        List<String> chunkIds,
        List<String> factKeys
) {

    public ModelSegment {
        chunkIds = chunkIds == null ? List.of() : List.copyOf(chunkIds);
        factKeys = factKeys == null ? List.of() : List.copyOf(factKeys);
    }
}

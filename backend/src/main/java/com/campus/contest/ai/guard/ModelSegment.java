package com.campus.contest.ai.guard;

import java.util.List;

/**
 * 模型输出的结构化 segment。
 *
 * <p>kind: DOC（知识库 chunk）、DB（工具事实）、TRANSITION（过渡句）。</p>
 *
 * @param kind    段落类型，取值 DOC / DB / TRANSITION
 * @param text    段落正文
 * @param chunkIds DOC 段引用的知识库 chunk ID 列表，非 DOC 段为空列表
 * @param factKeys DB 段引用的事实键列表，非 DB 段为空列表
 */
public record ModelSegment(
        String kind,
        String text,
        List<String> chunkIds,
        List<String> factKeys
) {

    /**
     * 紧凑构造：把 chunkIds 与 factKeys 归一化为不可变列表，避免下游空指针判断。
     */
    public ModelSegment {
        chunkIds = chunkIds == null ? List.of() : List.copyOf(chunkIds);
        factKeys = factKeys == null ? List.of() : List.copyOf(factKeys);
    }
}

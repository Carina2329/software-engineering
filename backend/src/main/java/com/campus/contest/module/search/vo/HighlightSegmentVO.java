package com.campus.contest.module.search.vo;

/**
 * 结构化高亮片段：只返回普通文本和是否命中，不返回 HTML 或可执行标记。
 *
 * @param text        片段文本
 * @param highlighted 是否是关键词命中片段
 */
public record HighlightSegmentVO(String text, boolean highlighted) {
}

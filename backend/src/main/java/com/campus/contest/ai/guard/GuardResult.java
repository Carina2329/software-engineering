package com.campus.contest.ai.guard;

import java.util.List;

/**
 * 后置守卫校验后的最终回答及统计信息。
 *
 * <p>只有通过引用/事实/数字校验的 segment 才会进入 {@code validSegments} 并拼装为
 * {@code answer}；被丢弃或触发拒答的细节记录在 {@code stats} 中，便于观测与调优。</p>
 *
 * @param answer        面向用户展示的最终回答文本
 * @param citations     回答中实际引用到的出处列表
 * @param validSegments 通过校验的结构化段落列表
 * @param stats         守卫过程统计（各类段落计数、丢弃数、拒答标记等）
 */
public record GuardResult(
        String answer,
        List<Citation> citations,
        List<ModelSegment> validSegments,
        GuardStats stats
) {
}

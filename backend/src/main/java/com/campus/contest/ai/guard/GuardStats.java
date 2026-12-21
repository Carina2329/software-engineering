package com.campus.contest.ai.guard;

import java.util.List;

/**
 * 后置守卫的统计快照，用于调用日志与质量观测。
 *
 * @param doc                 通过的 DOC 类段落数量
 * @param db                  通过的 DB 类段落数量
 * @param transition          通过的 TRANSITION 类过渡段落数量
 * @param dropped             因引用/事实校验失败被丢弃的段落数量
 * @param totalFactSegments   模型输出的 DB 类事实段落总数
 * @param refused             本次回答是否被判定为拒答
 * @param eligibilityCovered  资格相关结论是否已被事实覆盖
 * @param missingFactKeys     校验中发现缺失的事实键列表
 * @param conflictDropped     因与事实冲突而被丢弃的段落数量
 */
public record GuardStats(
        int doc,
        int db,
        int transition,
        int dropped,
        int totalFactSegments,
        boolean refused,
        boolean eligibilityCovered,
        List<String> missingFactKeys,
        int conflictDropped
) {
}

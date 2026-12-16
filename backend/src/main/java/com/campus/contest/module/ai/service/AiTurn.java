package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.Citation;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.ai.guard.ModelSegment;

import java.util.List;
import java.util.Map;

/**
 * 一次问答编排的完整结果，由流式服务拆成 SSE 事件并落库。
 */
public record AiTurn(
        String traceId,
        Long userId,
        String conversationId,
        Long messageId,
        AiIntent intent,
        String answer,
        List<Citation> citations,
        Map<String, Object> facts,
        EligibilityVerdict verdict,
        GuardStats guard,
        boolean refused,
        boolean degraded,
        String degradeReason,
        String status,
        Integer errorCode,
        String model,
        int tokensIn,
        int tokensOut,
        long modelFirstTokenMs,
        long firstByteMs,
        long totalMs,
        String toolSummaryJson,
        String retrievalSummaryJson,
        String promptVersion,
        List<ModelSegment> validSegments
) {
}

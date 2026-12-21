package com.campus.contest.module.ai.service;

import com.campus.contest.ai.guard.Citation;
import com.campus.contest.ai.guard.GuardStats;
import com.campus.contest.ai.guard.ModelSegment;

import java.util.List;
import java.util.Map;

/**
 * 一次问答编排的完整结果，由流式服务拆成 SSE 事件并落库。
 *
 * <p>该对象只在后端编排层内部流转，不直接作为接口响应返回；流式服务按字段
 * 组装 SSE 事件，并把消息、引用、调用元数据分别落库。所有时间字段单位为毫秒。</p>
 *
 * @param traceId             本次请求的链路追踪 ID，用于日志与审计关联
 * @param userId              发起提问的当前用户 ID，由后端从认证上下文取得
 * @param conversationId      对话会话标识
 * @param messageId           落库后的助手消息 ID
 * @param intent              确定性路由得到的意图分类
 * @param answer              最终对外输出的回答正文（已通过引用守卫）
 * @param citations           回答引用的知识/数据来源列表
 * @param facts               本次编排收集到的后端事实键值，用于覆盖校验与调试
 * @param verdict             资格类问题的确定性结论，非资格问题为 null
 * @param guard               引用守卫的统计信息
 * @param refused             是否因越界或校验失败被拒绝作答
 * @param degraded            是否进入降级回答（模型不可用或被守卫整段剔除）
 * @param degradeReason       降级原因说明，未降级时为 null
 * @param status              本次调用的最终状态
 * @param errorCode           错误码，成功时为 null
 * @param model               实际调用的模型名称
 * @param tokensIn            模型输入 token 数
 * @param tokensOut           模型输出 token 数
 * @param modelFirstTokenMs   模型首个 token 返回耗时
 * @param firstByteMs         向客户端输出首个字节的耗时
 * @param totalMs             整轮编排总耗时
 * @param toolSummaryJson     工具调用摘要的 JSON 文本
 * @param retrievalSummaryJson 知识检索摘要的 JSON 文本
 * @param promptVersion       本次使用的 prompt 版本号
 * @param validSegments       通过引用守卫校验的模型输出分段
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

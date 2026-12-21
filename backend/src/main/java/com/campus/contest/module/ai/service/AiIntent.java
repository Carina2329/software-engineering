package com.campus.contest.module.ai.service;

/**
 * AI 助手单轮问答的意图分类。
 *
 * <p>意图由 {@link IntentRouter} 按确定性关键词表判定，不交给模型选择，
 * 用于决定调用哪些只读工具、是否需要资格结论以及回答的边界。枚举本身
 * 不携带任何业务字段，只是路由与编排阶段的分支标签。</p>
 */
public enum AiIntent {
    /** 报名资格类问题，需要调用 checkCanRegister 等工具并由后端给出确定性结论。 */
    ELIGIBILITY,
    /** 查询当前用户队伍与报名进度，只返回数量、状态与驳回原因。 */
    MY_STATUS,
    /** 赛程、截止时间、起止日期等时间类问题。 */
    TIME_SCHEDULE,
    /** 作品材料、文件格式、大小、必填项等提交要求问题。 */
    MATERIAL_REQUIREMENT,
    /** 规则、章程、通知原文与流程类问题，允许走知识检索。 */
    RULE_QA,
    /** 越界问题（获奖/分数预测、代写代做等），直接拒绝，不调用模型与工具。 */
    OUT_OF_SCOPE,
    /** 未命中任何关键词的普通问题，按通用问答处理。 */
    GENERAL
}

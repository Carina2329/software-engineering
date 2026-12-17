package com.campus.contest.module.ai.service;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 确定性意图路由。v1 不交给模型选择意图与工具，降低不可控性。
 */
@Component
public class IntentRouter {

    private static final List<String> OUT_OF_SCOPE = List.of(
            "保研", "加分", "获奖预测", "能拿几等奖", "预测分数", "代写", "帮我写",
            "帮我做", "打分", "打个分", "能得多少分", "一等奖", "二等奖", "三等奖", "推荐信"
    );
    private static final List<String> ELIGIBILITY = List.of(
            "能不能报", "能报吗", "能报名", "可以报", "报名资格", "资格", "还差什么", "驳回",
            "卡在哪", "不符合", "不能报", "能不能参加", "报名条件", "为什么被退",
            "够不够", "名额已满", "补报"
    );
    private static final List<String> MY_STATUS = List.of(
            "我的队伍", "报名状态", "队伍状态", "审核进度", "教师确认", "报名进度", "报名轮次", "我的报名"
    );
    private static final List<String> MATERIAL = List.of(
            "材料", "文件", "提交什么", "附件", "格式", "大小", "必填"
    );
    private static final List<String> TIME = List.of(
            "截止", "什么时候", "时间", "几号", "日期", "赛程", "开始", "结束"
    );
    private static final List<String> RULE = List.of(
            "规则", "章程", "通知", "要求", "怎么办", "怎么报", "如何报名", "流程", "原文", "政策"
    );

    public AiIntent route(String message) {
        String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (containsAny(text, OUT_OF_SCOPE)) {
            return AiIntent.OUT_OF_SCOPE;
        }
        if (containsAny(text, ELIGIBILITY)) {
            return AiIntent.ELIGIBILITY;
        }
        if (containsAny(text, MY_STATUS)) {
            return AiIntent.MY_STATUS;
        }
        if (containsAny(text, MATERIAL)) {
            return AiIntent.MATERIAL_REQUIREMENT;
        }
        if (containsAny(text, TIME)) {
            return AiIntent.TIME_SCHEDULE;
        }
        if (containsAny(text, RULE)) {
            return AiIntent.RULE_QA;
        }
        return AiIntent.GENERAL;
    }

    private boolean containsAny(String text, List<String> keywords) {
        return keywords.stream().anyMatch(text::contains);
    }
}

package com.campus.contest.module.ai.service;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 确定性意图路由。v1 不交给模型选择意图与工具，降低不可控性。
 */
@Component
public class IntentRouter {

    /**
     * 两类越界：一是获奖/评分预测，二是代写代做。词表按语义类补全，
     * 不写成整句，避免把「证书由谁发放」这类规则问题误判为越界。
     */
    private static final List<String> OUT_OF_SCOPE = List.of(
            "保研", "加分", "获奖预测", "获奖概率", "能不能获奖", "容易获奖",
            "能拿奖", "能拿几等奖", "能拿几等", "预测分数", "预测能",
            "代写", "代做", "帮我写", "帮我做", "帮我生成", "帮我制作", "帮我设计",
            "帮我出一份", "写一份", "做一份", "出个方案", "出个ppt",
            "打分", "打个分", "能得多少分", "一等奖", "二等奖", "三等奖", "推荐信"
    );
    /** 报名资格相关关键词，命中后路由为 ELIGIBILITY 并触发资格工具。 */
    private static final List<String> ELIGIBILITY = List.of(
            "能不能报", "能报吗", "能报名", "可以报", "报名资格", "资格", "还差什么", "驳回",
            "卡在哪", "不符合", "不能报", "能不能参加", "报名条件", "为什么被退",
            "够不够", "名额已满", "补报"
    );
    /** 我的队伍与报名进度相关关键词，命中后路由为 MY_STATUS。 */
    private static final List<String> MY_STATUS = List.of(
            "我的队伍", "报名状态", "队伍状态", "审核进度", "教师确认", "报名进度", "报名轮次", "我的报名"
    );
    /** 作品材料与提交要求相关关键词，命中后路由为 MATERIAL_REQUIREMENT。 */
    private static final List<String> MATERIAL = List.of(
            "材料", "文件", "提交什么", "附件", "格式", "大小", "必填"
    );
    /** 赛程与时间相关关键词，命中后路由为 TIME_SCHEDULE。 */
    private static final List<String> TIME = List.of(
            "截止", "什么时候", "时间", "几号", "日期", "赛程", "开始", "结束"
    );
    /** 规则、章程与流程类关键词，命中后路由为 RULE_QA。 */
    private static final List<String> RULE = List.of(
            "规则", "章程", "通知", "要求", "怎么办", "怎么报", "如何报名", "流程", "原文", "政策"
    );

    /**
     * 按关键词表把用户问题路由到唯一意图。
     *
     * <p>优先级固定为：越界 → 资格 → 我的状态 → 材料要求 → 时间赛程 → 规则问答 →
     * 通用。越界判定放在最前，确保“帮我写一份报名材料”这类请求先被拒绝而不是
     * 被当作材料问题；先命中先返回，未命中任何词表时落到 GENERAL。空消息按空串
     * 处理，直接返回 GENERAL，不抛异常。</p>
     */
    public AiIntent route(String message) {
        // 统一转小写并使用根区域设置，避免服务器语言环境影响大小写转换结果。
        String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
        // 越界优先级最高：先拦截预测获奖/分数与代写代做类请求。
        if (containsAny(text, OUT_OF_SCOPE)) {
            return AiIntent.OUT_OF_SCOPE;
        }
        // 命中报名资格关键词时路由为资格意图。
        if (containsAny(text, ELIGIBILITY)) {
            return AiIntent.ELIGIBILITY;
        }
        // 命中我的队伍/报名进度关键词时路由为状态意图。
        if (containsAny(text, MY_STATUS)) {
            return AiIntent.MY_STATUS;
        }
        // 命中材料/文件要求关键词时路由为材料要求意图。
        if (containsAny(text, MATERIAL)) {
            return AiIntent.MATERIAL_REQUIREMENT;
        }
        // 命中截止/时间/赛程关键词时路由为时间赛程意图。
        if (containsAny(text, TIME)) {
            return AiIntent.TIME_SCHEDULE;
        }
        // 命中规则/章程/流程关键词时路由为规则问答意图。
        if (containsAny(text, RULE)) {
            return AiIntent.RULE_QA;
        }
        // 所有词表都未命中时落到通用意图。
        return AiIntent.GENERAL;
    }

    /** 判断文本中是否包含词表中的任意一个关键词。 */
    private boolean containsAny(String text, List<String> keywords) {
        // 流式判断关键词表中是否存在文本包含的词。
        return keywords.stream().anyMatch(text::contains);
    }
}

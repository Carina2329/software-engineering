package com.campus.contest.module.contest.enums;

/** 赛程节点类型；用于在届次下配置额外的时间节点。 */
public enum MilestoneNodeType {
    /** 报名截止节点。 */
    REGISTER_END,
    /** 作品提交截止节点。 */
    WORK_END,
    /** 评审节点。 */
    REVIEW,
    /** 公示节点。 */
    PUBLISH;

    /** 解析节点类型文本，忽略大小写和首尾空白。 */
    public static MilestoneNodeType parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("赛程节点类型不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("赛程节点类型只能是 REGISTER_END、WORK_END、REVIEW 或 PUBLISH");
        }
    }
}

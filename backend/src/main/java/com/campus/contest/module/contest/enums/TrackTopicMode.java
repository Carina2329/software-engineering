package com.campus.contest.module.contest.enums;

/**
 * 赛道内容模式。每个赛道独立配置一种，冻结为四种取值。
 */
public enum TrackTopicMode {
    /** 不设置赛题，报名时无需选赛题。 */
    NO_TOPIC,
    /** 整条赛道只有一个固定赛题，报名时自动使用。 */
    SINGLE_TOPIC,
    /** 赛道下有多道固定赛题，报名时按限额选择。 */
    PRESET_TOPICS,
    /** 学生自拟项目/选题，不占用固定赛题名额。 */
    SELF_PROPOSED;

    /** 解析赛道内容模式，忽略大小写和首尾空白。 */
    public static TrackTopicMode parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("内容模式不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "内容模式只能是 NO_TOPIC、SINGLE_TOPIC、PRESET_TOPICS 或 SELF_PROPOSED"
            );
        }
    }
}

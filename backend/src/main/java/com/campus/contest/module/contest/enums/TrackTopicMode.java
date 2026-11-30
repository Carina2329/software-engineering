package com.campus.contest.module.contest.enums;

/**
 * 赛道内容模式。每个赛道独立配置一种，冻结为四种取值。
 */
public enum TrackTopicMode {
    NO_TOPIC,
    SINGLE_TOPIC,
    PRESET_TOPICS,
    SELF_PROPOSED;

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

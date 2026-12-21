package com.campus.contest.module.contest.enums;

/** 队伍人数模式：FIXED 固定人数，RANGE 允许在最小/最大人数之间。 */
public enum TeamSizeMode {
    /** 固定人数，minTeamSize 必须等于 maxTeamSize。 */
    FIXED,
    /** 范围人数，minTeamSize <= 队伍人数 <= maxTeamSize。 */
    RANGE;

    /** 解析队伍人数模式，忽略大小写和首尾空白。 */
    public static TeamSizeMode parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("队伍人数模式不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("队伍人数模式只能是 FIXED 或 RANGE");
        }
    }
}

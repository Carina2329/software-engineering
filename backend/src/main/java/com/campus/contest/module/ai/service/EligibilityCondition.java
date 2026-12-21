package com.campus.contest.module.ai.service;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * 一条可单独核验的报名条件。key 固定为
 * team_size / cross_school / school_verified / deadline / school_quota，
 * 由后端按届次配置生成，模型只能引用不能改写。
 *
 * <p>{@code satisfied} 为 null 表示本次依据不足以判断（例如未取到队伍人数）。</p>
 */
public record EligibilityCondition(
        String key,
        String label,
        String requirement,
        String current,
        Boolean satisfied
) {

    public static final String KEY_TEAM_SIZE = "team_size";
    public static final String KEY_CROSS_SCHOOL = "cross_school";
    public static final String KEY_SCHOOL_VERIFIED = "school_verified";
    public static final String KEY_DEADLINE = "deadline";
    public static final String KEY_SCHOOL_QUOTA = "school_quota";

    /** 用于判断这条条件是否已经在回答正文里被提到过，不进入 JSON。 */
    @JsonIgnore
    public List<String> matchWords() {
        return switch (key) {
            case KEY_TEAM_SIZE -> List.of("人数", "队伍规模");
            case KEY_CROSS_SCHOOL -> List.of("跨校", "外校", "其他学校");
            case KEY_SCHOOL_VERIFIED -> List.of("认证", "学校归属", "审核通过");
            case KEY_DEADLINE -> List.of("截止", "报名时间");
            case KEY_SCHOOL_QUOTA -> List.of("名额");
            default -> List.of(label);
        };
    }
}

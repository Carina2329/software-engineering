package com.campus.contest.module.contest.enums;

import java.util.Arrays;

/** 参赛资格入口模式，决定搜索/推荐时是否需要资格名单授权。 */
public enum EntryMode {
    /** 公开报名，符合可见范围和赛程的登录用户可报名。 */
    OPEN,
    /** 邀请制，只对 edition_entry_grant 中直接授权的用户/学号开放。 */
    INVITED,
    /** 晋级制，同样依赖资格名单授权。 */
    QUALIFIED;

    /** 解析资格模式文本，忽略大小写和首尾空白。 */
    public static EntryMode parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("参赛资格模式不能为空");
        }
        String normalized = value.trim().toUpperCase();
        return Arrays.stream(values())
                .filter(item -> item.name().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "参赛资格模式只能是 OPEN、INVITED 或 QUALIFIED"
                ));
    }
}

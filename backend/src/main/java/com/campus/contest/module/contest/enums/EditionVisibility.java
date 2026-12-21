package com.campus.contest.module.contest.enums;

import java.util.Arrays;

/** 届次可见范围；权限过滤器会结合当前用户学校、省份、组织授权判断能否看到。 */
public enum EditionVisibility {
    /** 草稿，普通用户永远不可见。 */
    DRAFT,
    /** 不公开列出，只有被组织授权到具体赛事/届次的用户可见。 */
    UNLISTED,
    /** 本校可见，要求 school_id 等于当前用户学校。 */
    SCHOOL,
    /** 本省可见，要求 province_code 等于当前用户学校所在省份。 */
    PROVINCE,
    /** 所有登录用户可见。 */
    PUBLIC;

    /** 解析可见范围文本，忽略大小写和首尾空白。 */
    public static EditionVisibility parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("可见范围不能为空");
        }
        String normalized = value.trim().toUpperCase();
        return Arrays.stream(values())
                .filter(item -> item.name().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "可见范围只能是 DRAFT、UNLISTED、SCHOOL、PROVINCE 或 PUBLIC"
                ));
    }
}

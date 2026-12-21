package com.campus.contest.module.contest.enums;

import java.util.Arrays;

/** 届次生命周期状态；数据库保存前面的数字，接口和 ES 使用枚举名。 */
public enum EditionStatus {
    /** 草稿，只有管理端可见，普通用户搜索/推荐应过滤掉。 */
    DRAFT(0),
    /** 报名中。 */
    REGISTERING(1),
    /** 作品提交中。 */
    SUBMITTING(2),
    /** 评审中。 */
    REVIEWING(3),
    /** 公示中。 */
    PUBLISHING(4),
    /** 已归档，只读保留。 */
    ARCHIVED(5);

    /** 对应 contest_edition.status 的数据库整数值，不能随意调整顺序。 */
    private final int databaseValue;

    EditionStatus(int databaseValue) {
        this.databaseValue = databaseValue;
    }

    /** 返回数据库存的数字状态。 */
    public int getDatabaseValue() {
        return databaseValue;
    }

    /** 普通用户可见状态白名单：除 DRAFT 外都允许进入检索（具体权限仍由可见范围决定）。 */
    public boolean isVisibleToOrdinaryUser() {
        return this != DRAFT;
    }

    /** 从数据库 int 值反查枚举；未知数字直接失败，避免把非法状态当成普通状态。 */
    public static EditionStatus fromDatabaseValue(Integer value) {
        return Arrays.stream(values())
                .filter(status -> status.databaseValue == value)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("未知的届次状态值: " + value));
    }

    /** 从请求参数解析状态名称，忽略大小写和首尾空白。 */
    public static EditionStatus parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("届次状态不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "届次状态只能是 DRAFT、REGISTERING、SUBMITTING、REVIEWING、PUBLISHING 或 ARCHIVED"
            );
        }
    }
}

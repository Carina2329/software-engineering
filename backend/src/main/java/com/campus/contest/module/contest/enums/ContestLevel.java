package com.campus.contest.module.contest.enums;

/** 竞赛级别：校级、省级、国家级，决定组织范围、学校/省份字段和可见性校验。 */
public enum ContestLevel {
    /** 校级竞赛，必须绑定具体学校。 */
    SCHOOL,
    /** 省级竞赛，必须绑定省份编码。 */
    PROVINCE,
    /** 国家级竞赛，通常对所有满足可见范围的用户开放。 */
    NATIONAL;

    /** 解析接口传入的级别文本，忽略首尾空白和大小写；非法值统一转成参数错误。 */
    public static ContestLevel parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("竞赛级别不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("竞赛级别只能是 SCHOOL、PROVINCE 或 NATIONAL");
        }
    }
}

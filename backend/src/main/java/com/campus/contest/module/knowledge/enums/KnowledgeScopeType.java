package com.campus.contest.module.knowledge.enums;

import java.util.Arrays;

/**
 * 知识库文档的作用范围类型。
 *
 * <p>范围决定索引文档写入的安全字段以及检索时的可见性过滤：
 * GLOBAL 对所有登录用户公开；PROVINCE 按省份；SCHOOL 按学校；
 * CONTEST 与 EDITION 面向竞赛/届次上下文。</p>
 */
public enum KnowledgeScopeType {
    /** 全局范围，所有登录用户可见（检索要求 visibility=PUBLIC）。 */
    GLOBAL,
    /** 省份范围，按 province_code 匹配。 */
    PROVINCE,
    /** 竞赛范围，可按 owner_org_id 授权，或在届次上下文内按所属竞赛命中。 */
    CONTEST,
    /** 届次范围，按 edition_id 匹配。 */
    EDITION,
    /** 学校范围，按 school_id 匹配。 */
    SCHOOL;

    /**
     * 解析范围字符串，忽略首尾空白与大小写。
     *
     * <p>空值或非法值抛出 {@link IllegalArgumentException}，由调用方转换为业务错误。</p>
     */
    public static KnowledgeScopeType parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("知识库范围不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("知识库范围只能是 GLOBAL/PROVINCE/CONTEST/EDITION/SCHOOL");
        }
    }

    /**
     * 按 JSON/配置传入的字符串匹配枚举，大小写不敏感。
     *
     * <p>与 {@link #parse(String)} 不同，这里不做 trim 归一化；匹配不到时抛出异常。</p>
     */
    public static KnowledgeScopeType fromJson(String value) {
        return Arrays.stream(values())
                .filter(type -> type.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知知识库范围: " + value));
    }
}

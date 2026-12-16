package com.campus.contest.module.knowledge.enums;

import java.util.Arrays;

public enum KnowledgeScopeType {
    GLOBAL,
    PROVINCE,
    CONTEST,
    EDITION,
    SCHOOL;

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

    public static KnowledgeScopeType fromJson(String value) {
        return Arrays.stream(values())
                .filter(type -> type.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知知识库范围: " + value));
    }
}

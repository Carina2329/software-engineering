package com.campus.contest.module.work.enums;

public enum WorkMaterialMode {
    DISABLED,
    OPTIONAL,
    REQUIRED;

    public static WorkMaterialMode parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("作品材料模式不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "作品材料模式只能是 DISABLED、OPTIONAL 或 REQUIRED"
            );
        }
    }
}

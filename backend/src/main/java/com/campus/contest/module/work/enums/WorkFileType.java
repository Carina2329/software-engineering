package com.campus.contest.module.work.enums;

public enum WorkFileType {
    MAIN_DOCUMENT(1),
    CODE_ARCHIVE(2);

    private final int databaseValue;

    WorkFileType(int databaseValue) {
        this.databaseValue = databaseValue;
    }

    public int databaseValue() {
        return databaseValue;
    }

    public static WorkFileType parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("作品附件类型不能为空");
        }
        String normalized = value.trim().toUpperCase();
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            try {
                int numeric = Integer.parseInt(normalized);
                for (WorkFileType type : values()) {
                    if (type.databaseValue == numeric) {
                        return type;
                    }
                }
            } catch (NumberFormatException ignored) {
                // Fall through to the unified error below.
            }
            throw new IllegalArgumentException(
                    "作品附件类型只能是 MAIN_DOCUMENT 或 CODE_ARCHIVE"
            );
        }
    }
}

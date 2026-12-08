package com.campus.contest.module.work.enums;

public enum WorkSubmissionStatus {
    DRAFT(0),
    SUBMITTED(1),
    WITHDRAWN(2);

    private final int databaseValue;

    WorkSubmissionStatus(int databaseValue) {
        this.databaseValue = databaseValue;
    }

    public int databaseValue() {
        return databaseValue;
    }

    public static WorkSubmissionStatus fromDatabaseValue(Integer value) {
        if (value != null) {
            for (WorkSubmissionStatus status : values()) {
                if (status.databaseValue == value) {
                    return status;
                }
            }
        }
        throw new IllegalArgumentException("未知作品状态：" + value);
    }

    public static WorkSubmissionStatus parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("作品状态不能为空");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("作品状态非法：" + value);
        }
    }
}

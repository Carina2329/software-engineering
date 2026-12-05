package com.campus.contest.searchsync.config;

import java.util.Locale;

public enum SyncMode {
    BOOTSTRAP("bootstrap"),
    INCREMENTAL("incremental"),
    BOOTSTRAP_THEN_INCREMENTAL("bootstrap-then-incremental");

    private final String cliValue;

    SyncMode(String cliValue) {
        this.cliValue = cliValue;
    }

    public String cliValue() {
        return cliValue;
    }

    public static SyncMode parse(String value) {
        String normalized = value == null
                ? BOOTSTRAP.cliValue
                : value.trim().toLowerCase(Locale.ROOT);
        for (SyncMode mode : values()) {
            if (mode.cliValue.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("unsupported mode: " + value);
    }
}

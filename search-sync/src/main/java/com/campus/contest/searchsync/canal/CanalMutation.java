package com.campus.contest.searchsync.canal;

import com.alibaba.otter.canal.protocol.CanalEntry;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record CanalMutation(
        String schemaName,
        String tableName,
        CanalEntry.EventType eventType,
        Map<String, String> before,
        Map<String, String> after,
        String binlogFile,
        long binlogPosition,
        Instant executeTime,
        String eventId
) {

    public CanalMutation {
        before = Collections.unmodifiableMap(new LinkedHashMap<>(before));
        after = Collections.unmodifiableMap(new LinkedHashMap<>(after));
    }

    public String value(String column) {
        String value = after.get(column);
        return value != null ? value : before.get(column);
    }

    public long longValue(String column) {
        String value = value(column);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Canal event " + eventId + " is missing column " + column
            );
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalStateException(
                    "Canal event " + eventId + " has invalid numeric column "
                            + column + ": " + value,
                    exception
            );
        }
    }
}

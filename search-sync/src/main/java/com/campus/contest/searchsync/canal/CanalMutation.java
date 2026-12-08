package com.campus.contest.searchsync.canal;

import com.alibaba.otter.canal.protocol.CanalEntry;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条 MySQL 行变化事件。
 *
 * <p>before/after 是不可变映射，避免下游规划器修改 Canal 原始事件。
 * UPDATE 的 ID 通常存在 after；DELETE 的 ID 需要从 before 取得。</p>
 */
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
        // 复制并冻结列映射，防止后续处理修改事件原始快照。
        before = Collections.unmodifiableMap(new LinkedHashMap<>(before));
        after = Collections.unmodifiableMap(new LinkedHashMap<>(after));
    }

    /** 优先读取变化后的值，DELETE 时回退到变化前。 */
    public String value(String column) {
        String value = after.get(column);
        return value != null ? value : before.get(column);
    }

    /** 把业务主键转换为 long，并在错误中包含事件和字段信息。 */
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

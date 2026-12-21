package com.campus.contest.searchsync.canal;

import com.alibaba.otter.canal.protocol.CanalEntry;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条 MySQL 行变化事件。
 *
 * <p>这是对 Canal protobuf 事件的内部简化模型。before/after 是不可变列映射，
 * 避免下游规划器修改 Canal 原始数据；UPDATE 的列值通常取 after，DELETE 的旧值
 * 只能从 before 取得。</p>
 *
 * @param schemaName     数据库名，例如 contest_db
 * @param tableName      发生变化的表名
 * @param eventType      INSERT / UPDATE / DELETE
 * @param before         变更前的列名到值映射，INSERT 时为空
 * @param after          变更后的列名到值映射，DELETE 时为空
 * @param binlogFile     该事件所在 binlog 文件
 * @param binlogPosition 该事件在 binlog 文件中的偏移
 * @param executeTime    数据库执行该事务的时间
 * @param eventId        用于日志和 checkpoint 审计的稳定事件标识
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
        // 复制并冻结列映射，防止后续规划器或重试逻辑修改事件的原始行快照。
        // 这里只复制 Map 本身，列值是 String，天然不可变。
        before = Collections.unmodifiableMap(new LinkedHashMap<>(before));
        after = Collections.unmodifiableMap(new LinkedHashMap<>(after));
    }

    /** 优先读取变化后的值；DELETE 没有 after 时回退到 before。用于统一取主键。 */
    public String value(String column) {
        String value = after.get(column);
        return value != null ? value : before.get(column);
    }

    /** 把业务主键转换为 long；缺列或非数字时带上事件 ID 和列名抛出明确异常。 */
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

package com.campus.contest.searchsync.document;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 数据库 DATETIME 到 ES OffsetDateTime 的固定转换。
 *
 * <p>项目业务时区固定为 Asia/Shanghai。显式加 +08:00 可避免服务器 JVM 默认
 * 时区不同导致同一 DATETIME 写入 ES 后偏移八小时。</p>
 */
final class OccurredAt {

    /** 中国标准时间固定为 +08:00，不受服务器 JVM 默认时区影响。 */
    private static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);

    /** 工具类不允许实例化。 */
    private OccurredAt() {
    }

    /** NULL 保持 NULL，非空时间附加 +08:00。 */
    static OffsetDateTime from(LocalDateTime value) {
        return value == null ? null : value.atOffset(SHANGHAI_OFFSET);
    }
}

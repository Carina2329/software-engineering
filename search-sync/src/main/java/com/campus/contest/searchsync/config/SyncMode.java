package com.campus.contest.searchsync.config;

import java.util.Locale;

/**
 * sync 的三种运行方式。
 *
 * <p>首次部署或索引 mapping 变化时使用 BOOTSTRAP_THEN_INCREMENTAL；
 * 已存在 READY checkpoint 时通常使用 INCREMENTAL；BOOTSTRAP 只做一次性重建。</p>
 */
public enum SyncMode {
    /** 只做一次全量重建，不接 Canal，要求全量期间数据稳定。 */
    BOOTSTRAP("bootstrap"),
    /** 从已有 READY checkpoint 恢复并持续消费 Canal，不再全量。 */
    INCREMENTAL("incremental"),
    /** 首次或重建时的推荐模式：先记位点、全量、补增量、切 alias、再持续增量。 */
    BOOTSTRAP_THEN_INCREMENTAL("bootstrap-then-incremental");

    private final String cliValue;

    SyncMode(String cliValue) {
        this.cliValue = cliValue;
    }

    public String cliValue() {
        return cliValue;
    }

    /** 解析忽略大小写，未提供时默认一次性 bootstrap。 */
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

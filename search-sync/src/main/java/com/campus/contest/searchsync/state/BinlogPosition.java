package com.campus.contest.searchsync.state;

/**
 * 一个可比较的 MySQL binlog 位点。
 *
 * <p>文件编号和文件内 position 共同决定先后顺序，用于 checkpoint 防倒退。</p>
 *
 * @param file     MySQL binlog 文件名，例如 mysql-bin.000007
 * @param position 该文件中的字节偏移，必须不小于 binlog 文件头位置 4
 */
public record BinlogPosition(String file, long position) implements Comparable<BinlogPosition> {

    public BinlogPosition {
        // 构造时就拒绝空文件名和非法偏移，避免把坏位点写进 checkpoint。
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("Binlog file must not be blank");
        }
        if (position < 4) {
            throw new IllegalArgumentException("Binlog position must be at least 4");
        }
        file = file.trim();
    }

    @Override
    /** 先比较文件名，文件名相同再比较文件内 position；用于判断新旧位点是否前进。 */
    public int compareTo(BinlogPosition other) {
        int fileComparison = file.compareTo(other.file);
        if (fileComparison != 0) {
            return fileComparison;
        }
        return Long.compare(position, other.position);
    }
}

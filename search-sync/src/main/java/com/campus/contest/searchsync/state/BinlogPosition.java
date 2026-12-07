package com.campus.contest.searchsync.state;

/**
 * 一个可比较的 MySQL binlog 位点。
 *
 * <p>文件编号和文件内 position 共同决定先后顺序，用于 checkpoint 防倒退。</p>
 */
public record BinlogPosition(String file, long position) implements Comparable<BinlogPosition> {

    public BinlogPosition {
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("Binlog file must not be blank");
        }
        if (position < 4) {
            throw new IllegalArgumentException("Binlog position must be at least 4");
        }
        file = file.trim();
    }

    @Override
    /** 先比较文件名，再比较文件内 position。 */
    public int compareTo(BinlogPosition other) {
        int fileComparison = file.compareTo(other.file);
        if (fileComparison != 0) {
            return fileComparison;
        }
        return Long.compare(position, other.position);
    }
}

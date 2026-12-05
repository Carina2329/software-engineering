package com.campus.contest.searchsync.state;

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
    public int compareTo(BinlogPosition other) {
        int fileComparison = file.compareTo(other.file);
        if (fileComparison != 0) {
            return fileComparison;
        }
        return Long.compare(position, other.position);
    }
}

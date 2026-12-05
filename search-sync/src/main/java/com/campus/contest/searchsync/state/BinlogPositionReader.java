package com.campus.contest.searchsync.state;

public interface BinlogPositionReader {

    BinlogPosition current();

    void requireAvailable(BinlogPosition position);
}

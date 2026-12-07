package com.campus.contest.searchsync.state;

/** 读取当前 MySQL binlog 位点，并检查 checkpoint 文件是否仍可回放。 */
public interface BinlogPositionReader {

    /** 读取 SHOW MASTER STATUS 的当前位点。 */
    BinlogPosition current();

    /** 若 checkpoint binlog 已被清理，要求重新全量，不能静默跳到最新位点。 */
    void requireAvailable(BinlogPosition position);
}

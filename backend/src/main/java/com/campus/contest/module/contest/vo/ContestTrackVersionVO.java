package com.campus.contest.module.contest.vo;

/** 修改赛道后返回的新版本号，用于乐观锁串行化后续编辑。 */
public record ContestTrackVersionVO(String id, int version) {
}

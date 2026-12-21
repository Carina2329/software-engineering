package com.campus.contest.module.contest.vo;

/** 修改固定赛题后返回的新版本号，下一次编辑必须携带它。 */
public record ContestTopicVersionVO(String id, int version) {
}

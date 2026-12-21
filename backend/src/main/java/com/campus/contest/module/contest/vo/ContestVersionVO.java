package com.campus.contest.module.contest.vo;

/** 修改竞赛系列后返回 ID 和递增后的版本号。 */
public record ContestVersionVO(
        String id,
        int version
) {
}

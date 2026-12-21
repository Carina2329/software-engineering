package com.campus.contest.module.contest.model;

/**
 * 报名解析后的赛道视图：把赛道配置和当前占用情况合并给业务使用。
 *
 * @param trackId        赛道 ID
 * @param trackName      赛道名称
 * @param maxTeams       名额上限；null 表示不限额
 * @param occupiedCount  已占用名额数
 * @param defaultTrack   是否为隐藏默认赛道
 */
public record ResolvedTrack(
        Long trackId,
        String trackName,
        Integer maxTeams,
        Integer occupiedCount,
        boolean defaultTrack
) {
    /** 是否设置了名额上限；调用方据此决定是否做容量校验。 */
    public boolean limited() {
        return maxTeams != null;
    }
}

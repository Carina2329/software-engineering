package com.campus.contest.module.team.support.model;

/**
 * 赛道名额占用结果快照，记录赛道、上限、占用数和是否受限/已占用。
 */
public record TrackQuotaReservation(
        Long trackId,
        String trackName,
        Integer maxTeams,
        Integer occupiedCount,
        boolean limited,
        boolean held
) {
}

package com.campus.contest.module.team.support.model;

public record TrackQuotaReservation(
        Long trackId,
        String trackName,
        Integer maxTeams,
        Integer occupiedCount,
        boolean limited,
        boolean held
) {
}

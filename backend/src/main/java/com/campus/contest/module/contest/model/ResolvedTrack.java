package com.campus.contest.module.contest.model;

public record ResolvedTrack(
        Long trackId,
        String trackName,
        Integer maxTeams,
        Integer occupiedCount,
        boolean defaultTrack
) {
    public boolean limited() {
        return maxTeams != null;
    }
}

package com.campus.contest.ai.guard;

import java.util.List;

public record GuardStats(
        int doc,
        int db,
        int transition,
        int dropped,
        int totalFactSegments,
        boolean refused,
        boolean eligibilityCovered,
        List<String> missingFactKeys,
        int conflictDropped
) {
}

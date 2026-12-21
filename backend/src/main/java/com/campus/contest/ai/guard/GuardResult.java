package com.campus.contest.ai.guard;

import java.util.List;

public record GuardResult(
        String answer,
        List<Citation> citations,
        List<ModelSegment> validSegments,
        GuardStats stats
) {
}

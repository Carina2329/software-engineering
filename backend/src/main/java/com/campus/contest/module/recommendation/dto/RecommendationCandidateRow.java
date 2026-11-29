package com.campus.contest.module.recommendation.dto;

import java.time.LocalDateTime;

public record RecommendationCandidateRow(
        Long editionId,
        Long contestId,
        String editionName,
        String contestName,
        String seriesCode,
        String level,
        String category,
        LocalDateTime registerDeadline
) {
}

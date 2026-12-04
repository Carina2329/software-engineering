package com.campus.contest.searchsync.model;

import java.time.LocalDateTime;

public record ContestSearchRow(
        long editionId,
        long contestId,
        String contestName,
        String seriesCode,
        String category,
        String categoryName,
        String level,
        String organizer,
        String intro,
        String editionName,
        int year,
        int statusCode,
        String visibility,
        Long ownerOrgId,
        Long schoolId,
        String provinceCode,
        LocalDateTime registerDeadline,
        LocalDateTime workDeadline,
        LocalDateTime updatedAt
) {
}

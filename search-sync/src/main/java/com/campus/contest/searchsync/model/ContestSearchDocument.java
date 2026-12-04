package com.campus.contest.searchsync.model;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record ContestSearchDocument(
        String editionId,
        String contestId,
        String contestName,
        String seriesCode,
        String category,
        String categoryName,
        String level,
        String organizer,
        String intro,
        String editionName,
        int year,
        String status,
        String visibility,
        String ownerOrgId,
        String schoolId,
        String provinceCode,
        OffsetDateTime registerDeadline,
        OffsetDateTime workDeadline,
        OffsetDateTime updatedAt,
        Map<String, Object> suggest
) {
    public static Map<String, Object> suggest(String contestName, String editionName) {
        List<String> inputs = contestName.equals(editionName)
                ? List.of(contestName)
                : List.of(contestName, editionName);
        return Map.of("input", inputs, "weight", 10);
    }
}

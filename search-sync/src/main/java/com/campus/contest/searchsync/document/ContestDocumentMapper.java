package com.campus.contest.searchsync.document;

import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.model.ContestSearchRow;

public final class ContestDocumentMapper {

    public ContestSearchDocument map(ContestSearchRow row) {
        return new ContestSearchDocument(
                Long.toString(row.editionId()),
                Long.toString(row.contestId()),
                row.contestName(),
                row.seriesCode(),
                row.category(),
                row.categoryName(),
                row.level(),
                row.organizer(),
                row.intro(),
                row.editionName(),
                row.year(),
                statusName(row.statusCode()),
                row.visibility(),
                row.ownerOrgId() == null ? null : Long.toString(row.ownerOrgId()),
                row.schoolId() == null ? null : Long.toString(row.schoolId()),
                row.provinceCode(),
                OccurredAt.from(row.registerDeadline()),
                OccurredAt.from(row.workDeadline()),
                OccurredAt.from(row.updatedAt()),
                ContestSearchDocument.suggest(row.contestName(), row.editionName())
        );
    }

    private String statusName(int statusCode) {
        return switch (statusCode) {
            case 0 -> "DRAFT";
            case 1 -> "REGISTERING";
            case 2 -> "SUBMITTING";
            case 3 -> "REVIEWING";
            case 4 -> "PUBLISHING";
            case 5 -> "ARCHIVED";
            default -> throw new IllegalArgumentException(
                    "unsupported contest edition status: " + statusCode
            );
        };
    }
}

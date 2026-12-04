package com.campus.contest.searchsync.document;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

final class OccurredAt {

    private static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);

    private OccurredAt() {
    }

    static OffsetDateTime from(LocalDateTime value) {
        return value == null ? null : value.atOffset(SHANGHAI_OFFSET);
    }
}

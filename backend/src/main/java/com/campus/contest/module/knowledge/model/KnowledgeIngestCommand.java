package com.campus.contest.module.knowledge.model;

import java.nio.file.Path;
import java.time.LocalDateTime;

public record KnowledgeIngestCommand(
        Path file,
        String title,
        String scopeType,
        String scopeId,
        String provinceCode,
        Long contestId,
        Long editionId,
        Long schoolId,
        Long uploadedBy,
        LocalDateTime effectiveFrom,
        LocalDateTime effectiveTo,
        boolean publish
) {
}

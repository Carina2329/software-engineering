package com.campus.contest.module.review.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ReviewRankingRow(
        Long submissionId,
        Long registrationId,
        String teamName,
        String membersSnapshot,
        LocalDateTime submitTime,
        Long assignmentId,
        Integer assignmentStatus,
        BigDecimal totalScore
) {
}

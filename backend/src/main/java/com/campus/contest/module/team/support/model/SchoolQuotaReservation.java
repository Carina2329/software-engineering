package com.campus.contest.module.team.support.model;

/**
 * 学校名额占用结果快照，记录名额 ID、上限、已用数量以及是否受限/已占用。
 */
public record SchoolQuotaReservation(
        Long quotaId,
        Long schoolId,
        Integer maxTeams,
        Integer usedTeams,
        boolean limited,
        boolean held
) {
}

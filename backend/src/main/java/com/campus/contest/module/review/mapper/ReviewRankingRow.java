package com.campus.contest.module.review.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 评审成绩排名候选行（{@link ReviewRankingMapper#selectCandidates} 的查询结果投影）。
 *
 * <p><b>【功能说明】</b>每个对象代表“一份作品 × 一位评委的评审指派”一行：
 * submissionId / registrationId / teamName / membersSnapshot / submitTime 是作品与队伍维度（同一作品多行重复），
 * assignmentId / assignmentStatus / totalScore 是指派维度。Service 按 submissionId 分组后，
 * 用分组的行数判断有效评审数（2~3），用 assignmentStatus 判断是否全部完成（3），用 totalScore 计算平均分。</p>
 *
 * @param submissionId    作品 ID（work_submission.id）
 * @param registrationId  报名 ID（team_registration.id）
 * @param teamName        队伍名称（team.team_name）
 * @param membersSnapshot 报名时冻结的成员快照 JSON（team_registration.members_snapshot）
 * @param submitTime      作品提交时间（work_submission.submit_time）
 * @param assignmentId    评审指派 ID（review_assignment.id）
 * @param assignmentStatus 指派状态：1/2 进行中，3 已完成，4 已取消（SQL 已排除 4）
 * @param totalScore      该评委给出的总分（0~100，Service 会做范围校验）
 */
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
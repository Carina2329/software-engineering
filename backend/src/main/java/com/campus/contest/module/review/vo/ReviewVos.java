package com.campus.contest.module.review.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 评审模块（review）的响应 VO 集合。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>封装方式：用一个 final 工具类集中存放所有 record 类型的响应对象，无业务逻辑。</li>
 *   <li>分组：评分维度 Rubric 系列、评审指派 Assignment、AvailableReviewer 与 Cancel 系列、盲评提交 Blind、Score 与 ReviewSubmitVO、
 *       进度 SubmissionProgress 与 ReviewProgressPageVO、<b>评审成绩排名 ReviewRankingItemVO 与 ReviewRankingVO</b>（EP-120/EP-121，本任务范围）。</li>
 *   <li>字段命名：Java 侧驼峰，通过 {@code @JsonProperty} 映射为 snake_case，与 OpenAPI 契约一致。</li>
 * </ul>
 *
 * <p><b>【功能实现说明（排名部分）】</b></p>
 * <ul>
 *   <li>{@link ReviewRankingItemVO} 对应排名列表的一行：名次、作品 ID、学校名、队伍名、成员姓名列表、平均分（字符串，固定 2 位小数）；</li>
 *   <li>{@link ReviewRankingVO} 是接口响应主体：items（按名次排列）、completedCount（全部已完成评审的作品数）、
 *       exportCount（本次返回/导出的条数，受 top_n 限制）；</li>
 *   <li>由 ReviewRankingServiceImpl 组装，ReviewRankingExcelService 把 items 写成 Excel 行。</li>
 * </ul>
 */
public final class ReviewVos {
    private ReviewVos() {}

    public record RubricVO(
            String id,
            @JsonProperty("dimension_name") String dimensionName,
            String weight,
            @JsonProperty("score_range") String scoreRange,
            String description,
            @JsonProperty("sort_no") int sortNo,
            int version
    ) {}

    public record RubricPageVO(
            @JsonProperty("rubric_version") int rubricVersion,
            @JsonProperty("rubric_frozen_at") OffsetDateTime rubricFrozenAt,
            List<RubricVO> items
    ) {}

    public record RubricVersionVO(
            String id,
            int version,
            @JsonProperty("rubric_version") int rubricVersion
    ) {}

    public record RubricDeleteVO(
            String id,
            boolean deleted,
            @JsonProperty("rubric_version") int rubricVersion
    ) {}

    public record AssignmentItemVO(
            String id,
            @JsonProperty("submission_id") String submissionId,
            @JsonProperty("reviewer_id") String reviewerId,
            String status,
            @JsonProperty("total_score") String totalScore,
            @JsonProperty("submitted_at") OffsetDateTime submittedAt,
            int version,
            @JsonProperty("contest_name") String contestName,
            @JsonProperty("edition_name") String editionName,
            @JsonProperty("work_title") String workTitle,
            @JsonProperty("completed_dimensions") int completedDimensions,
            @JsonProperty("total_dimensions") int totalDimensions,
            @JsonProperty("review_start") OffsetDateTime reviewStart,
            @JsonProperty("publish_start") OffsetDateTime publishStart
    ) {}

    public record AssignmentPageVO(
            List<AssignmentItemVO> items,
            long total,
            int page,
            int size,
            @JsonProperty("has_more") boolean hasMore
    ) {}

    public record AssignmentCreateVO(
            @JsonProperty("assignment_ids") List<String> assignmentIds,
            @JsonProperty("created_count") int createdCount
    ) {}

    public record AvailableReviewerVO(
            @JsonProperty("reviewer_id") String reviewerId,
            @JsonProperty("reviewer_name") String reviewerName
    ) {}

    public record AvailableReviewerPageVO(List<AvailableReviewerVO> items) {}

    public record CancelVO(
            @JsonProperty("assignment_id") String assignmentId,
            String status,
            int version
    ) {}

    public record BlindFileVO(
            @JsonProperty("file_id") String fileId,
            @JsonProperty("mime_type") String mimeType,
            @JsonProperty("file_size") long fileSize,
            @JsonProperty("sort_no") int sortNo
    ) {}

    public record BlindMaterialVO(
            @JsonProperty("submission_material_id") String submissionMaterialId,
            @JsonProperty("material_name") String materialName,
            @JsonProperty("material_type") String materialType,
            @JsonProperty("sort_no") int sortNo,
            @JsonProperty("url_value") String urlValue,
            List<BlindFileVO> files
    ) {}

    public record ScoreVO(
            @JsonProperty("rubric_id") String rubricId,
            String score,
            String comment
    ) {}

    public record BlindSubmissionVO(
            @JsonProperty("assignment_id") String assignmentId,
            String status,
            @JsonProperty("submission_id") String submissionId,
            @JsonProperty("version_no") int versionNo,
            @JsonProperty("work_title") String workTitle,
            String summary,
            @JsonProperty("track_name_snapshot") String trackNameSnapshot,
            @JsonProperty("topic_mode_snapshot") String topicModeSnapshot,
            @JsonProperty("single_topic_title_snapshot") String singleTopicTitleSnapshot,
            @JsonProperty("single_topic_description_snapshot") String singleTopicDescriptionSnapshot,
            @JsonProperty("topic_name_snapshot") String topicNameSnapshot,
            @JsonProperty("topic_description_snapshot") String topicDescriptionSnapshot,
            @JsonProperty("project_name") String projectName,
            @JsonProperty("project_direction") String projectDirection,
            @JsonProperty("project_description") String projectDescription,
            @JsonProperty("tech_keywords") String techKeywords,
            @JsonProperty("innovation_summary") String innovationSummary,
            List<BlindMaterialVO> materials,
            List<RubricVO> dimensions,
            List<ScoreVO> scores,
            @JsonProperty("total_score") String totalScore,
            String comment,
            int version,
            @JsonProperty("contest_name") String contestName,
            @JsonProperty("edition_name") String editionName,
            @JsonProperty("review_start") OffsetDateTime reviewStart,
            @JsonProperty("publish_start") OffsetDateTime publishStart,
            @JsonProperty("can_score") boolean canScore,
            @JsonProperty("read_only") boolean readOnly
    ) {}

    public record ScoreSaveVO(
            @JsonProperty("assignment_id") String assignmentId,
            @JsonProperty("total_score") String totalScore,
            String status,
            int version
    ) {}

    public record ReviewSubmitVO(
            @JsonProperty("assignment_id") String assignmentId,
            String status
    ) {}

    public record AssignmentResultVO(
            @JsonProperty("assignment_id") String assignmentId,
            @JsonProperty("reviewer_id") String reviewerId,
            String status,
            @JsonProperty("total_score") String totalScore,
            List<ScoreVO> scores
    ) {}

    public record SubmissionProgressVO(
            @JsonProperty("submission_id") String submissionId,
            @JsonProperty("work_title") String workTitle,
            @JsonProperty("effective_assignment_count") long effectiveAssignmentCount,
            @JsonProperty("submitted_count") long submittedCount,
            @JsonProperty("cancelled_count") long cancelledCount,
            @JsonProperty("results_released") boolean resultsReleased,
            @JsonProperty("average_score") String averageScore,
            @JsonProperty("assignment_results") List<AssignmentResultVO> assignmentResults
    ) {}

    public record ReviewProgressPageVO(
            List<SubmissionProgressVO> items,
            long total,
            int page,
            int size,
            @JsonProperty("has_more") boolean hasMore
    ) {}

    /** 排名条目：名次、作品 ID、学校名、队伍名、成员姓名列表、最终平均分（2 位小数字符串）。 */
    public record ReviewRankingItemVO(
            @JsonProperty("rank_no") int rankNo,
            @JsonProperty("submission_id") String submissionId,
            @JsonProperty("school_name") String schoolName,
            @JsonProperty("team_name") String teamName,
            @JsonProperty("member_names") List<String> memberNames,
            @JsonProperty("average_score") String averageScore
    ) {}

    /** 评审成绩排名响应：按名次排列的条目、已完成评审作品总数、本次返回/导出条数（受 top_n 限制）。 */
    public record ReviewRankingVO(
            List<ReviewRankingItemVO> items,
            @JsonProperty("completed_count") long completedCount,
            @JsonProperty("export_count") long exportCount
    ) {}
}

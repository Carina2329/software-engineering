package com.campus.contest.module.review.service;

import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.vo.ReviewVos;
import java.util.List;

public interface ReviewManagementService {
    List<ReviewVos.RubricVO> listRubrics(Long editionId);
    ReviewVos.RubricVersionVO createRubric(Long editionId, ReviewDtos.RubricCreateRequest request, String key);
    ReviewVos.RubricVersionVO updateRubric(Long rubricId, ReviewDtos.RubricUpdateRequest request, String key);
    ReviewVos.RubricDeleteVO deleteRubric(Long rubricId, Integer rubricVersion, String key);
    ReviewVos.AssignmentPageVO listAssignments(Long editionId, Long reviewerId, String status,
                                               int page, int size, String sort);
    ReviewVos.AssignmentCreateVO assign(ReviewDtos.AssignmentCreateRequest request, String key);
    ReviewVos.AvailableReviewerPageVO availableReviewers(Long submissionId, String q, int size);
    ReviewVos.CancelVO cancel(Long assignmentId, ReviewDtos.CancelRequest request, String key);
    ReviewVos.BlindSubmissionVO blindSubmission(Long assignmentId);
    ReviewVos.ScoreSaveVO saveScores(
            Long assignmentId, ReviewDtos.ScoreSaveRequest request, String key);
    ReviewVos.ReviewSubmitVO submitReview(
            Long assignmentId, ReviewDtos.ReviewSubmitRequest request, String key);
    ReviewVos.ReviewProgressPageVO reviewProgress(
            Long editionId, Long submissionId, int page, int size);
}

package com.campus.contest.module.review.controller;

import com.campus.contest.common.Result;
import com.campus.contest.common.log.OperationLog;
import com.campus.contest.module.review.dto.ReviewDtos;
import com.campus.contest.module.review.service.ReviewManagementService;
import com.campus.contest.module.review.vo.ReviewVos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ReviewController {
    private final ReviewManagementService service;

    @GetMapping("/editions/{edition_id}/rubrics")
    @PreAuthorize("hasAuthority('review:rubric:list')")
    public Result<ReviewVos.RubricPageVO> rubrics(@PathVariable("edition_id") Long editionId) {
        return Result.ok(service.listRubrics(editionId));
    }

    @PostMapping("/editions/{edition_id}/rubrics")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('review:rubric:create')")
    public Result<ReviewVos.RubricVersionVO> createRubric(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody ReviewDtos.RubricCreateRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.createRubric(editionId, request, key));
    }

    @PatchMapping("/rubrics/{rubric_id}")
    @PreAuthorize("hasAuthority('review:rubric:update')")
    public Result<ReviewVos.RubricVersionVO> updateRubric(
            @PathVariable("rubric_id") Long rubricId,
            @Valid @RequestBody ReviewDtos.RubricUpdateRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.updateRubric(rubricId, request, key));
    }

    @DeleteMapping("/rubrics/{rubric_id}")
    @PreAuthorize("hasAuthority('review:rubric:delete')")
    public Result<ReviewVos.RubricDeleteVO> deleteRubric(
            @PathVariable("rubric_id") Long rubricId,
            @RequestParam("rubric_version") Integer rubricVersion,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.deleteRubric(rubricId, rubricVersion, key));
    }

    @GetMapping("/review-assignments")
    @PreAuthorize("hasAuthority('review:assignment:list')")
    public Result<ReviewVos.AssignmentPageVO> assignments(
            @RequestParam(value = "edition_id", required = false) Long editionId,
            @RequestParam(value = "reviewer_id", required = false) Long reviewerId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sort", required = false) String sort) {
        return Result.ok(service.listAssignments(editionId, reviewerId, status, page, size, sort));
    }

    @PostMapping("/review-assignments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('review:assignment:create')")
    public Result<ReviewVos.AssignmentCreateVO> assign(
            @Valid @RequestBody ReviewDtos.AssignmentCreateRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.assign(request, key));
    }

    @GetMapping("/submissions/{submission_id}/available-reviewers")
    @PreAuthorize("hasAuthority('review:assignment:create')")
    public Result<ReviewVos.AvailableReviewerPageVO> available(
            @PathVariable("submission_id") Long submissionId,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.ok(service.availableReviewers(submissionId, q, size));
    }

    @PostMapping("/review-assignments/{assignment_id}/cancel")
    @PreAuthorize("hasAuthority('review:assignment:cancel')")
    public Result<ReviewVos.CancelVO> cancel(
            @PathVariable("assignment_id") Long assignmentId,
            @Valid @RequestBody ReviewDtos.CancelRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.cancel(assignmentId, request, key));
    }

    @GetMapping("/review-assignments/{assignment_id}")
    @PreAuthorize("hasAuthority('review:assignment:view')")
    public Result<ReviewVos.BlindSubmissionVO> blindSubmission(
            @PathVariable("assignment_id") Long assignmentId) {
        return Result.ok(service.blindSubmission(assignmentId));
    }

    @PutMapping("/review-assignments/{assignment_id}/scores")
    @PreAuthorize("hasAuthority('review:score:submit')")
    @OperationLog(module = "REVIEW", operation = "REVIEW_SCORE_SAVE", persistDb = false)
    public Result<ReviewVos.ScoreSaveVO> saveScores(
            @PathVariable("assignment_id") Long assignmentId,
            @Valid @RequestBody ReviewDtos.ScoreSaveRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.saveScores(assignmentId, request, key));
    }

    @PostMapping("/review-assignments/{assignment_id}/submit")
    @PreAuthorize("hasAuthority('review:score:submit')")
    @OperationLog(module = "REVIEW", operation = "REVIEW_SCORE_SUBMIT", persistDb = false)
    public Result<ReviewVos.ReviewSubmitVO> submitReview(
            @PathVariable("assignment_id") Long assignmentId,
            @Valid @RequestBody ReviewDtos.ReviewSubmitRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        return Result.ok(service.submitReview(assignmentId, request, key));
    }

    @GetMapping("/editions/{edition_id}/review-progress")
    @PreAuthorize("hasAuthority('review:progress:view') and hasAuthority('review:result:view')")
    public Result<ReviewVos.ReviewProgressPageVO> reviewProgress(
            @PathVariable("edition_id") Long editionId,
            @RequestParam(value = "submission_id", required = false) Long submissionId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.ok(service.reviewProgress(editionId, submissionId, page, size));
    }
}

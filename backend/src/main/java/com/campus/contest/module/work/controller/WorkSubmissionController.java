package com.campus.contest.module.work.controller;

import com.campus.contest.common.Result;
import com.campus.contest.common.log.OperationLog;
import com.campus.contest.module.work.dto.WorkFileSetRequest;
import com.campus.contest.module.work.dto.WorkSubmissionCreateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionPageQuery;
import com.campus.contest.module.work.dto.WorkSubmissionUpdateRequest;
import com.campus.contest.module.work.dto.WorkSubmissionVersionRequest;
import com.campus.contest.module.work.service.WorkSubmissionService;
import com.campus.contest.module.work.vo.WorkSubmissionDetailVO;
import com.campus.contest.module.work.vo.WorkSubmissionPageVO;
import com.campus.contest.module.work.vo.WorkSubmissionVersionVO;
import com.campus.contest.module.work.vo.WorkMaterialFilesVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class WorkSubmissionController {

    private final WorkSubmissionService submissionService;

    /** EP-036 */
    @GetMapping("/editions/{edition_id}/submissions")
    @PreAuthorize("hasAuthority('submission:list')")
    public Result<WorkSubmissionPageVO> list(
            @PathVariable("edition_id") Long editionId,
            @Valid @ModelAttribute WorkSubmissionPageQuery query,
            @RequestParam(value = "team_id", required = false) String teamId
    ) {
        query.setTeamId(teamId);
        return Result.ok(submissionService.list(editionId, query));
    }

    /** EP-037 */
    @PostMapping("/teams/{team_id}/submissions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('submission:create')")
    public Result<WorkSubmissionVersionVO> create(
            @PathVariable("team_id") Long teamId,
            @Valid @RequestBody WorkSubmissionCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.create(teamId, request, idempotencyKey));
    }

    /** EP-038 */
    @GetMapping("/submissions/{submission_id}")
    @PreAuthorize("hasAuthority('submission:view')")
    public Result<WorkSubmissionDetailVO> detail(
            @PathVariable("submission_id") Long submissionId
    ) {
        return Result.ok(submissionService.detail(submissionId));
    }

    /** EP-039 */
    @PatchMapping("/submissions/{submission_id}")
    @PreAuthorize("hasAuthority('submission:update')")
    public Result<WorkSubmissionVersionVO> update(
            @PathVariable("submission_id") Long submissionId,
            @Valid @RequestBody WorkSubmissionUpdateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.update(submissionId, request, idempotencyKey));
    }

    /** EP-040 */
    @PostMapping("/submissions/{submission_id}/submit")
    @PreAuthorize("hasAuthority('submission:submit')")
    @OperationLog(module = "WORK", operation = "WORK_SUBMISSION_SUBMIT", persistDb = false)
    public Result<WorkSubmissionVersionVO> submit(
            @PathVariable("submission_id") Long submissionId,
            @Valid @RequestBody WorkSubmissionVersionRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.submit(
                submissionId, request.getVersion(), idempotencyKey
        ));
    }

    /** 作品撤回，复用提交权限。 */
    @PostMapping("/submissions/{submission_id}/withdraw")
    @PreAuthorize("hasAuthority('submission:submit')")
    @OperationLog(module = "WORK", operation = "WORK_SUBMISSION_WITHDRAW", persistDb = false)
    public Result<WorkSubmissionVersionVO> withdraw(
            @PathVariable("submission_id") Long submissionId,
            @Valid @RequestBody WorkSubmissionVersionRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.withdraw(
                submissionId, request.getVersion(), idempotencyKey
        ));
    }

    /** EP-041，按材料快照整体替换当前草稿文件集合。 */
    @PutMapping("/submissions/{submission_id}/materials/{submission_material_id}/files")
    @PreAuthorize("hasAuthority('submission:file:add')")
    public Result<WorkMaterialFilesVO> setFiles(
            @PathVariable("submission_id") Long submissionId,
            @PathVariable("submission_material_id") Long submissionMaterialId,
            @Valid @RequestBody WorkFileSetRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.setFiles(
                submissionId, submissionMaterialId, request, idempotencyKey
        ));
    }

    /** EP-112，移除材料中的单个文件。 */
    @DeleteMapping(
            "/submissions/{submission_id}/materials/{submission_material_id}/files/{file_id}"
    )
    @PreAuthorize("hasAuthority('submission:file:add')")
    public Result<WorkMaterialFilesVO> removeFile(
            @PathVariable("submission_id") Long submissionId,
            @PathVariable("submission_material_id") Long submissionMaterialId,
            @PathVariable("file_id") Long fileId,
            @RequestParam("version") Integer version,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(submissionService.removeFile(
                submissionId, submissionMaterialId, fileId, version, idempotencyKey
        ));
    }
}

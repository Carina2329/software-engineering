package com.campus.contest.module.work.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.work.dto.EditionWorkPolicyUpdateRequest;
import com.campus.contest.module.work.service.EditionWorkPolicyService;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/editions")
@RequiredArgsConstructor
public class EditionWorkPolicyController {

    private final EditionWorkPolicyService policyService;

    /** EP-109 */
    @GetMapping("/{edition_id}/work-policy")
    @PreAuthorize("isAuthenticated()")
    public Result<EditionWorkPolicyVO> studentPolicy(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(policyService.getStudentPolicy(editionId));
    }

    /** EP-110 */
    @GetMapping("/{edition_id}/work-policy/manage")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<EditionWorkPolicyVO> managePolicy(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(policyService.getManagePolicy(editionId));
    }

    /** EP-111 */
    @PatchMapping("/{edition_id}/work-policy")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<EditionWorkPolicyVO> updatePolicy(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody EditionWorkPolicyUpdateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(policyService.update(editionId, request, idempotencyKey));
    }
}

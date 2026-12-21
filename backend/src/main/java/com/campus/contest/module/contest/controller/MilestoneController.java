package com.campus.contest.module.contest.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.contest.dto.MilestoneUpdateRequest;
import com.campus.contest.module.contest.service.MilestoneService;
import com.campus.contest.module.contest.vo.MilestoneVersionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 赛程节点编辑入口；节点归属的届次必须处于可编辑状态，并由 Service 再做范围校验。 */
@RestController
@RequestMapping("/api/v1/milestones")
@RequiredArgsConstructor
public class MilestoneController {

    /** 赛程节点业务服务。 */
    private final MilestoneService milestoneService;

    /** EP-022：按节点 ID 修改名称、时间或启用状态；幂等键可选，version 必填。 */
    @PatchMapping("/{milestone_id}")
    @PreAuthorize("hasAuthority('edition:milestone:update')")
    public Result<MilestoneVersionVO> update(
            @PathVariable("milestone_id") Long milestoneId,
            @Valid @RequestBody MilestoneUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(milestoneService.update(milestoneId, request, idempotencyKey));
    }
}

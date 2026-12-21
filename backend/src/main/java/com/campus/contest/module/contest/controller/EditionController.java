package com.campus.contest.module.contest.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.contest.dto.EditionPublishRequest;
import com.campus.contest.module.contest.dto.EditionUpdateRequest;
import com.campus.contest.module.contest.dto.MilestoneCreateRequest;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.module.contest.service.MilestoneService;
import com.campus.contest.module.contest.vo.EditionDetailVO;
import com.campus.contest.module.contest.vo.EditionPublishVO;
import com.campus.contest.module.contest.vo.EditionVersionVO;
import com.campus.contest.module.contest.vo.MilestoneCreateVO;
import com.campus.contest.module.contest.vo.MilestoneVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 届次详情、编辑、发布与赛程节点入口控制器。
 *
 * <p>发布是不可逆的状态变更，单独由 edition:publish 权限保护，并要求必填幂等键；
 * 查询类和修改类接口在 Service 层继续做资源归属校验。</p>
 */
@RestController
@RequestMapping("/api/v1/editions")
@RequiredArgsConstructor
public class EditionController {

    /** 届次主业务服务。 */
    private final EditionService editionService;
    /** 赛程节点服务。 */
    private final MilestoneService milestoneService;

    /** EP-017：查询届次详情；动态计算报名是否开放、提交是否开放以及是否只读。 */
    @GetMapping("/{edition_id}")
    @PreAuthorize("isAuthenticated()")
    public Result<EditionDetailVO> get(@PathVariable("edition_id") Long editionId) {
        return Result.ok(editionService.get(editionId));
    }

    /** EP-018：编辑届次；请求携带 version 防止两个管理员同时改同一届次造成覆盖。 */
    @PatchMapping("/{edition_id}")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<EditionVersionVO> update(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody EditionUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(editionService.update(editionId, request, idempotencyKey));
    }

    /** EP-019：发布届次；发布前会校验赛程、队伍规则、赛道与固定赛题等配置是否完整。 */
    @PostMapping("/{edition_id}/publish")
    @PreAuthorize("hasAuthority('edition:publish')")
    public Result<EditionPublishVO> publish(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody EditionPublishRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(editionService.publish(editionId, request, idempotencyKey));
    }

    /** EP-020：查看届次下启用的赛程节点，时间统一返回带 +08:00 的格式。 */
    @GetMapping("/{edition_id}/milestones")
    @PreAuthorize("isAuthenticated()")
    public Result<List<MilestoneVO>> listMilestones(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(milestoneService.list(editionId));
    }

    /** EP-021：为届次新增赛程节点；创建属于写操作，因此要求 Idempotency-Key。 */
    @PostMapping("/{edition_id}/milestones")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('edition:milestone:create')")
    public Result<MilestoneCreateVO> createMilestone(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody MilestoneCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(milestoneService.create(editionId, request, idempotencyKey));
    }
}

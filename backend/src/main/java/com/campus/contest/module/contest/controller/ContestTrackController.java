package com.campus.contest.module.contest.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.contest.dto.ContestTopicCreateRequest;
import com.campus.contest.module.contest.dto.ContestTopicUpdateRequest;
import com.campus.contest.module.contest.dto.ContestTrackCreateRequest;
import com.campus.contest.module.contest.dto.ContestTrackUpdateRequest;
import com.campus.contest.module.contest.service.ContestTrackService;
import com.campus.contest.module.contest.vo.ContestTopicVO;
import com.campus.contest.module.contest.vo.ContestTopicVersionVO;
import com.campus.contest.module.contest.vo.ContestTrackVO;
import com.campus.contest.module.contest.vo.ContestTrackVersionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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
 * 报名赛道与固定赛题控制器。
 *
 * <p>读取接口区分学生视图和管理视图；写接口统一要求 edition:update 权限，
 * 再由 ContestTrackService 检查赛道所属届次及管理员的数据范围。</p>
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ContestTrackController {

    /** 赛道、赛题业务服务。 */
    private final ContestTrackService trackService;

    /** EP-102：学生视角查询赛道，只返回启用、可见且属于当前用户可访问届次的赛道。 */
    @GetMapping("/editions/{edition_id}/tracks")
    @PreAuthorize("isAuthenticated()")
    public Result<List<ContestTrackVO>> listTracks(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(trackService.listStudentTracks(editionId));
    }

    /** EP-103：管理员视角查询赛道，可看到隐藏项和占用数量，用于管理页面。 */
    @GetMapping("/editions/{edition_id}/tracks/manage")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<List<ContestTrackVO>> listManageTracks(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(trackService.listManageTracks(editionId));
    }

    /** EP-104：在指定届次下创建赛道，返回赛道 ID 与初始版本号。 */
    @PostMapping("/editions/{edition_id}/tracks")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTrackVersionVO> createTrack(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody ContestTrackCreateRequest request,
            // 契约必填；Controller 声明 required=false，由 Service#requireIdempotencyKey 统一校验并返回 400 + 10001
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.createTrack(editionId, request, idempotencyKey));
    }

    /** EP-105：修改赛道；支持显式清空 max_teams，并用 version 乐观锁避免并发覆盖。 */
    @PatchMapping("/tracks/{track_id}")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTrackVersionVO> updateTrack(
            @PathVariable("track_id") Long trackId,
            @Valid @RequestBody ContestTrackUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.updateTrack(trackId, request, idempotencyKey));
    }

    /**
     * EP-106：查看赛道下的固定赛题。
     *
     * <p>同一个接口按调用者是否具备 edition:update 权限决定展示全部题目还是仅展示启用题目，
     * 但最终仍由 Service 校验届次可见范围。</p>
     */
    @GetMapping("/tracks/{track_id}/topics")
    @PreAuthorize("isAuthenticated()")
    public Result<List<ContestTopicVO>> listTopics(
            @PathVariable("track_id") Long trackId
    ) {
        return Result.ok(trackService.listTopics(trackId, hasEditionUpdateAuthority()));
    }

    /** EP-107：向赛道新增固定赛题。 */
    @PostMapping("/tracks/{track_id}/topics")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTopicVersionVO> createTopic(
            @PathVariable("track_id") Long trackId,
            @Valid @RequestBody ContestTopicCreateRequest request,
            // 契约必填；Controller 声明 required=false，由 Service#requireIdempotencyKey 统一校验并返回 400 + 10001
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.createTopic(trackId, request, idempotencyKey));
    }

    /** EP-108：修改固定赛题；模式、归属和发布后冻结规则由 Service 校验。 */
    @PatchMapping("/topics/{topic_id}")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTopicVersionVO> updateTopic(
            @PathVariable("topic_id") Long topicId,
            @Valid @RequestBody ContestTopicUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.updateTopic(topicId, request, idempotencyKey));
    }

    /** 从 Spring Security 上下文读取当前用户是否拥有届次管理权限，供只读查询选择展示视图。 */
    private boolean hasEditionUpdateAuthority() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("edition:update"::equals);
    }
}

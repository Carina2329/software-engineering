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

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ContestTrackController {

    private final ContestTrackService trackService;

    /** EP-102 */
    @GetMapping("/editions/{edition_id}/tracks")
    @PreAuthorize("isAuthenticated()")
    public Result<List<ContestTrackVO>> listTracks(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(trackService.listStudentTracks(editionId));
    }

    /** EP-103 */
    @GetMapping("/editions/{edition_id}/tracks/manage")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<List<ContestTrackVO>> listManageTracks(
            @PathVariable("edition_id") Long editionId
    ) {
        return Result.ok(trackService.listManageTracks(editionId));
    }

    /** EP-104 */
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

    /** EP-105 */
    @PatchMapping("/tracks/{track_id}")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTrackVersionVO> updateTrack(
            @PathVariable("track_id") Long trackId,
            @Valid @RequestBody ContestTrackUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.updateTrack(trackId, request, idempotencyKey));
    }

    /** EP-106 */
    @GetMapping("/tracks/{track_id}/topics")
    @PreAuthorize("isAuthenticated()")
    public Result<List<ContestTopicVO>> listTopics(
            @PathVariable("track_id") Long trackId
    ) {
        return Result.ok(trackService.listTopics(trackId, hasEditionUpdateAuthority()));
    }

    /** EP-107 */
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

    /** EP-108 */
    @PatchMapping("/topics/{topic_id}")
    @PreAuthorize("hasAuthority('edition:update')")
    public Result<ContestTopicVersionVO> updateTopic(
            @PathVariable("topic_id") Long topicId,
            @Valid @RequestBody ContestTopicUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(trackService.updateTopic(topicId, request, idempotencyKey));
    }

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

package com.campus.contest.module.recommendation.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.recommendation.dto.ContestDetailViewedRequest;
import com.campus.contest.module.recommendation.service.BehaviorEventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/behavior")
@RequiredArgsConstructor
public class BehaviorController {

    private final BehaviorEventService behaviorEventService;

    /** EP-100 */
    @PostMapping("/contest-detail-viewed")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("isAuthenticated()")
    public Result<Void> report(@Valid @RequestBody ContestDetailViewedRequest request) {
        behaviorEventService.recordContestDetailViewed(request);
        return Result.ok();
    }
}

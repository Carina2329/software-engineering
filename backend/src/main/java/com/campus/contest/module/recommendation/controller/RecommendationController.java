package com.campus.contest.module.recommendation.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.recommendation.service.RecommendationService;
import com.campus.contest.module.recommendation.vo.RecommendationVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService recommendationService;

    /** EP-101 */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public Result<RecommendationVO> list() {
        return Result.ok(recommendationService.currentRecommendations());
    }
}

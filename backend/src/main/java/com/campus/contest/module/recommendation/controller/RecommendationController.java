package com.campus.contest.module.recommendation.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.recommendation.service.RecommendationService;
import com.campus.contest.module.recommendation.vo.RecommendationVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 竞赛中心“为你推荐”区域的只读查询入口。
 *
 * <p>推荐结果由两部分组成：Redis 中基于浏览行为得到的分类偏好，以及 MySQL
 * 中真实存在的竞赛届次和报名状态。Controller 不自行拼装任何推荐条件，统一由
 * {@link RecommendationService} 保证行为特征、权限和初步资格筛选口径一致。</p>
 */
@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService recommendationService;

    /**
     * EP-101：查询当前登录用户的偏好分类和推荐届次。
     *
     * <p>没有有效偏好时仍返回成功，但 {@code preferred_category} 为 null、
     * {@code recommendations} 为空数组。前端据此隐藏推荐区，不会伪造兴趣或
     * 使用其他业务提醒冒充推荐结果。</p>
     */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public Result<RecommendationVO> list() {
        return Result.ok(recommendationService.currentRecommendations());
    }
}

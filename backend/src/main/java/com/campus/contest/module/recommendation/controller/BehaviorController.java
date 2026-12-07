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

/**
 * 学生竞赛浏览行为上报入口。
 *
 * <p>该 Controller 只接收 HTTP 请求并交给业务层处理。请求返回 202 表示事件已经
 * 通过当前应用校验并由 Kafka broker 接收，不代表 Flink 已经完成窗口聚合，也不
 * 代表竞赛中心马上就能看到新的偏好结果。</p>
 */
@RestController
@RequestMapping("/api/v1/behavior")
@RequiredArgsConstructor
public class BehaviorController {

    private final BehaviorEventService behaviorEventService;

    /**
     * EP-100：上报一次竞赛详情浏览。
     *
     * <p>前端在一次新的详情页加载成功时生成并提交 {@code event_id}。该 ID 用于
     * 识别网络重试是否属于同一次浏览；用户身份和竞赛分类不由前端决定，而是由
     * {@link BehaviorEventService} 根据登录状态和数据库事实补全。</p>
     */
    @PostMapping("/contest-detail-viewed")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("isAuthenticated()")
    public Result<Void> report(@Valid @RequestBody ContestDetailViewedRequest request) {
        behaviorEventService.recordContestDetailViewed(request);
        return Result.ok();
    }
}

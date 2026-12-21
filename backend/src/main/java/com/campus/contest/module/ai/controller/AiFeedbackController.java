package com.campus.contest.module.ai.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.ai.dto.AiFeedbackRequest;
import com.campus.contest.module.ai.service.AiFeedbackService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * EP-126：AI 回答反馈。
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiFeedbackController {

    private final AiFeedbackService feedbackService;

    /**
     * 提交对某条 AI 回答的反馈。
     *
     * <p>只要求已登录；消息归属校验与反馈内容校验由 {@link AiFeedbackService} 负责。</p>
     *
     * @param messageId 被反馈的 AI 消息 ID
     * @param request   反馈内容（评分与可选原因）
     * @return 统一响应结构，data 为服务层返回的结果摘要
     */
    @PostMapping("/messages/{id}/feedback")
    @PreAuthorize("isAuthenticated()")
    public Result<Map<String, Object>> feedback(
            @PathVariable("id") Long messageId,
            @RequestBody AiFeedbackRequest request
    ) {
        // 调用反馈服务提交反馈，并把服务层返回的摘要包装成统一成功响应
        return Result.ok(feedbackService.submit(messageId, request));
    }
}

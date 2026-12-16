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
 * EP-123：AI 回答反馈。
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiFeedbackController {

    private final AiFeedbackService feedbackService;

    @PostMapping("/messages/{id}/feedback")
    @PreAuthorize("isAuthenticated()")
    public Result<Map<String, Object>> feedback(
            @PathVariable("id") Long messageId,
            @RequestBody AiFeedbackRequest request
    ) {
        return Result.ok(feedbackService.submit(messageId, request));
    }
}

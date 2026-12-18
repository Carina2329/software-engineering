package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.ai.dto.AiFeedbackRequest;
import com.campus.contest.module.ai.entity.AiFeedbackDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
import com.campus.contest.module.ai.mapper.AiFeedbackMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 回答反馈。只能反馈自己的 assistant 消息；原因限 200 字并在落库前脱敏。
 */
@Service
@RequiredArgsConstructor
public class AiFeedbackService {

    private static final Set<String> RATINGS = Set.of("UP", "DOWN");
    private static final int MAX_REASON_LENGTH = 200;

    private final AiMessageMapper messageMapper;
    private final AiFeedbackMapper feedbackMapper;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public Map<String, Object> submit(Long messageId, AiFeedbackRequest request) {
        if (messageId == null) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "messageId 不能为空");
        }
        String rating = request == null || request.rating() == null
                ? ""
                : request.rating().trim().toUpperCase();
        if (!RATINGS.contains(rating)) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "rating 只能是 UP 或 DOWN");
        }
        Long userId = currentUserProvider.requireUserId();
        AiMessageDO message = messageMapper.selectById(messageId);
        if (message == null
                || !userId.equals(message.getUserId())
                || !"ASSISTANT".equals(message.getRole())) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    ErrorCode.RESOURCE_NOT_FOUND.getMessage()
            );
        }
        String reason = sanitizeReason(request.reason());
        LocalDateTime now = LocalDateTime.now(clock);
        AiFeedbackDO existing = feedbackMapper.selectOne(Wrappers.<AiFeedbackDO>lambdaQuery()
                .eq(AiFeedbackDO::getMessageId, messageId)
                .eq(AiFeedbackDO::getUserId, userId)
                .last("LIMIT 1"));
        AiFeedbackDO feedback = existing == null ? new AiFeedbackDO() : existing;
        feedback.setMessageId(messageId);
        feedback.setUserId(userId);
        feedback.setRating(rating);
        feedback.setReason(reason);
        feedback.setUpdatedAt(now);
        if (existing == null) {
            feedback.setCreatedAt(now);
            try {
                feedbackMapper.insert(feedback);
            } catch (org.springframework.dao.DuplicateKeyException duplicate) {
                // 并发提交时唯一键冲突，改为更新已有反馈，保持“重复提交会更新”的契约。
                AiFeedbackDO concurrent = feedbackMapper.selectOne(Wrappers.<AiFeedbackDO>lambdaQuery()
                        .eq(AiFeedbackDO::getMessageId, messageId)
                        .eq(AiFeedbackDO::getUserId, userId)
                        .last("LIMIT 1"));
                if (concurrent == null) {
                    throw duplicate;
                }
                feedback.setId(concurrent.getId());
                feedback.setCreatedAt(concurrent.getCreatedAt());
                feedbackMapper.updateById(feedback);
            }
        } else {
            feedbackMapper.updateById(feedback);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", feedback.getId() == null ? null : String.valueOf(feedback.getId()));
        result.put("message_id", String.valueOf(messageId));
        result.put("rating", rating);
        return result;
    }

    String sanitizeReason(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String value = raw.trim()
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "***")
                .replaceAll("1[3-9]\\d{9}", "***")
                .replaceAll("\\b\\d{6,}\\b", "***");
        value = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (value.length() > MAX_REASON_LENGTH) {
            value = value.substring(0, MAX_REASON_LENGTH);
        }
        return value.isBlank() ? null : value;
    }
}

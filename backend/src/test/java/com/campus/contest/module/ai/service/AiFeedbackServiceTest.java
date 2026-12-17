package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.ai.dto.AiFeedbackRequest;
import com.campus.contest.module.ai.entity.AiFeedbackDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
import com.campus.contest.module.ai.mapper.AiFeedbackMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiFeedbackServiceTest {

    @Mock
    private AiMessageMapper messageMapper;
    @Mock
    private AiFeedbackMapper feedbackMapper;
    @Mock
    private CurrentUserProvider currentUserProvider;

    private AiFeedbackService service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(currentUserProvider.requireUserId()).thenReturn(1001L);
        service = new AiFeedbackService(
                messageMapper,
                feedbackMapper,
                currentUserProvider,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
    }

    @Test
    void submits_feedback_for_own_assistant_message() {
        AiMessageDO message = new AiMessageDO();
        message.setId(55L);
        message.setUserId(1001L);
        message.setRole("ASSISTANT");
        when(messageMapper.selectById(55L)).thenReturn(message);
        when(feedbackMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        Map<String, Object> result = service.submit(55L, new AiFeedbackRequest("up", "  回答清楚  "));

        assertThat(result.get("message_id")).isEqualTo("55");
        assertThat(result.get("rating")).isEqualTo("UP");
        verify(feedbackMapper).insert(any(AiFeedbackDO.class));
    }

    @Test
    void rejects_foreign_or_non_assistant_message() {
        AiMessageDO message = new AiMessageDO();
        message.setId(55L);
        message.setUserId(2002L);
        message.setRole("ASSISTANT");
        when(messageMapper.selectById(55L)).thenReturn(message);

        assertThatThrownBy(() -> service.submit(55L, new AiFeedbackRequest("UP", null)))
                .isInstanceOf(BizException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode());
    }

    @Test
    void sanitizes_and_truncates_reason() {
        String raw = "我的手机 13812345678 邮箱 test@example.com 学号 2023123456 " + "很".repeat(300);
        String sanitized = service.sanitizeReason(raw);
        assertThat(sanitized).doesNotContain("13812345678")
                .doesNotContain("test@example.com")
                .doesNotContain("2023123456");
        assertThat(sanitized.length()).isLessThanOrEqualTo(200);
    }
}

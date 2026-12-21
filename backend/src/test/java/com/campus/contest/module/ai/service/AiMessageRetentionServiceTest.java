package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiMessageRetentionServiceTest {

    @Mock
    private AiMessageMapper messageMapper;
    @Mock
    private AiCallLogMapper callLogMapper;

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-12-19T02:30:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void purges_messages_older_than_30_days() {
        AiMessageRetentionService service = new AiMessageRetentionService(messageMapper, callLogMapper, clock);
        when(messageMapper.delete(any(Wrapper.class))).thenReturn(3);

        // 2026-12-19 10:30（Asia/Shanghai）清理 2026-11-19 10:30 之前的消息。
        assertThat(service.messageCutoff(LocalDateTime.now(clock)))
                .isEqualTo(LocalDateTime.parse("2026-11-19T10:30:00"));
        assertThat(service.purgeExpiredMessages(LocalDateTime.now(clock))).isEqualTo(3);
        verify(messageMapper).delete(any(Wrapper.class));
    }

    @Test
    void purges_call_logs_older_than_90_days() {
        AiMessageRetentionService service = new AiMessageRetentionService(messageMapper, callLogMapper, clock);
        when(callLogMapper.delete(any(Wrapper.class))).thenReturn(5);

        assertThat(service.callLogCutoff(LocalDateTime.now(clock)))
                .isEqualTo(LocalDateTime.parse("2026-09-20T10:30:00"));
        assertThat(service.purgeExpiredCallLogs(LocalDateTime.now(clock))).isEqualTo(5);
        verify(callLogMapper).delete(any(Wrapper.class));
    }

    @Test
    void retention_days_are_30_for_messages_and_90_for_call_logs() {
        assertThat(AiMessageRetentionService.MESSAGE_RETENTION_DAYS).isEqualTo(30);
        assertThat(AiMessageRetentionService.CALL_LOG_RETENTION_DAYS).isEqualTo(90);
    }

    @Test
    void scheduled_purge_uses_shanghai_zone() throws Exception {
        Method method = AiMessageRetentionService.class.getMethod("purgeExpiredData");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.cron()).isEqualTo("0 30 3 * * *");
        assertThat(scheduled.zone()).isEqualTo("Asia/Shanghai");
    }
}

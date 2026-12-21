package com.campus.contest.module.ai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.campus.contest.module.ai.entity.AiCallLogDO;
import com.campus.contest.module.ai.entity.AiMessageDO;
import com.campus.contest.module.ai.mapper.AiCallLogMapper;
import com.campus.contest.module.ai.mapper.AiMessageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * AI 隐私保留策略。
 *
 * <p>v1 为单轮问答，不加载历史：用户原文脱敏后与助手回答一起只保留 30 天；
 * ai_call_log 只保存调用元数据（trace、意图、耗时、状态），保留 90 天。
 * 两者均由本服务每天 03:30（Asia/Shanghai）清理，不保留 prompt 或回答原文。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiMessageRetentionService {

    static final int MESSAGE_RETENTION_DAYS = 30;
    static final int CALL_LOG_RETENTION_DAYS = 90;

    private final AiMessageMapper messageMapper;
    private final AiCallLogMapper callLogMapper;
    private final Clock clock;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Shanghai")
    public void purgeExpiredData() {
        LocalDateTime now = LocalDateTime.now(clock);
        int messages = purgeExpiredMessages(now);
        int callLogs = purgeExpiredCallLogs(now);
        if (messages > 0 || callLogs > 0) {
            log.info("purged {} expired AI messages and {} call logs", messages, callLogs);
        }
    }

    int purgeExpiredMessages(LocalDateTime now) {
        return messageMapper.delete(Wrappers.<AiMessageDO>lambdaQuery()
                .lt(AiMessageDO::getCreatedAt, messageCutoff(now)));
    }

    int purgeExpiredCallLogs(LocalDateTime now) {
        return callLogMapper.delete(Wrappers.<AiCallLogDO>lambdaQuery()
                .lt(AiCallLogDO::getCreatedAt, callLogCutoff(now)));
    }

    LocalDateTime messageCutoff(LocalDateTime now) {
        return now.minusDays(MESSAGE_RETENTION_DAYS);
    }

    LocalDateTime callLogCutoff(LocalDateTime now) {
        return now.minusDays(CALL_LOG_RETENTION_DAYS);
    }
}

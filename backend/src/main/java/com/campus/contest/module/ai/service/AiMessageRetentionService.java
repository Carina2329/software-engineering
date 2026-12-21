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

    /** 用户原文与助手回答的保留天数，超过该天数的消息在清理任务中被物理删除。 */
    static final int MESSAGE_RETENTION_DAYS = 30;
    /** 调用元数据（不含 prompt 与回答原文）的保留天数，长于消息本身以便排查调用质量。 */
    static final int CALL_LOG_RETENTION_DAYS = 90;

    private final AiMessageMapper messageMapper;
    private final AiCallLogMapper callLogMapper;
    /** 注入统一时钟，便于测试中以固定时间验证清理边界。 */
    private final Clock clock;

    /**
     * 每日定时清理过期的 AI 消息与调用日志。
     *
     * <p>按上海时区每天 03:30 执行，先以同一基准时间清理消息表，再清理调用日志表。
     * 只有实际删除了数据才输出 info 日志，避免空跑时刷屏；单条 delete 语句失败会直接
     * 抛出异常交由调度器记录，不做吞错重试。</p>
     */
    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Shanghai")
    public void purgeExpiredData() {
        // 同一轮清理共用同一个 now，保证两张表的截止时间基于同一时刻计算。
        LocalDateTime now = LocalDateTime.now(clock);
        // 清理超过 30 天的用户消息与助手回答，返回实际删除条数。
        int messages = purgeExpiredMessages(now);
        // 清理超过 90 天的调用元数据日志，返回实际删除条数。
        int callLogs = purgeExpiredCallLogs(now);
        // 仅在确实删除了数据时记录日志，避免空跑刷屏。
        if (messages > 0 || callLogs > 0) {
            // 输出本轮清理删除的消息数与调用日志数。
            log.info("purged {} expired AI messages and {} call logs", messages, callLogs);
        }
    }

    /**
     * 删除创建时间早于消息保留截止线的消息记录，返回删除条数。
     *
     * <p>包级可见，便于测试直接注入固定时间验证截止线，而无需等待定时任务触发。</p>
     */
    int purgeExpiredMessages(LocalDateTime now) {
        // 按创建时间早于消息保留截止线的条件批量物理删除过期消息。
        return messageMapper.delete(Wrappers.<AiMessageDO>lambdaQuery()
                // 截止线由 messageCutoff 计算，早于该时间的记录视为过期。
                .lt(AiMessageDO::getCreatedAt, messageCutoff(now)));
    }

    /**
     * 删除创建时间早于调用日志保留截止线的调用日志，返回删除条数。
     *
     * <p>与消息清理相互独立，调用日志表清理失败不影响消息表已完成的删除。</p>
     */
    int purgeExpiredCallLogs(LocalDateTime now) {
        // 按创建时间早于调用日志保留截止线的条件批量物理删除过期日志。
        return callLogMapper.delete(Wrappers.<AiCallLogDO>lambdaQuery()
                // 截止线由 callLogCutoff 计算，早于该时间的日志视为过期。
                .lt(AiCallLogDO::getCreatedAt, callLogCutoff(now)));
    }

    /** 计算消息清理的截止时间：当前时间往前推 {@link #MESSAGE_RETENTION_DAYS} 天。 */
    LocalDateTime messageCutoff(LocalDateTime now) {
        // 当前时间往前推 30 天得到消息清理截止时间。
        return now.minusDays(MESSAGE_RETENTION_DAYS);
    }

    /** 计算调用日志清理的截止时间：当前时间往前推 {@link #CALL_LOG_RETENTION_DAYS} 天。 */
    LocalDateTime callLogCutoff(LocalDateTime now) {
        // 当前时间往前推 90 天得到调用日志清理截止时间。
        return now.minusDays(CALL_LOG_RETENTION_DAYS);
    }
}

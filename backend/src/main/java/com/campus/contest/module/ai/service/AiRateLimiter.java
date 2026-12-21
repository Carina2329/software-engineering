package com.campus.contest.module.ai.service;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * AI 应用层限流：按用户每分钟/每日计数。Redis 不可用时 fail-closed，
 * 返回 503 + 50001，避免限流失效后请求击穿模型服务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiRateLimiter {

    /** 每日计数键按上海业务时区的自然日切分，避免服务器时区差异导致跨天口径不一致。 */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 日键的日期后缀格式，例如 20261221。 */
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final StringRedisTemplate redisTemplate;
    /** 每分钟与每日的请求上限配置，来自 AI 模块的 AiProperties。 */
    private final AiProperties properties;
    /** 注入统一时钟，保证分钟桶与自然日切分可测试。 */
    private final Clock clock;

    /**
     * 校验当前用户在 AI 链路上的请求频率，超出任一维度即拒绝。
     *
     * <p>步骤：先按“用户 + 分钟序号”自增分钟计数，首次自增时设置 2 分钟过期；
     * 超过每分钟上限立即抛限流异常；再按“用户 + 上海自然日”自增日计数，首次
     * 自增时设置 2 天过期；超过每日上限同样抛限流异常。</p>
     *
     * <p>失败语义：限流命中抛业务码 {@code RATE_LIMITED}（HTTP 429）；Redis 读写
     * 异常时 fail-closed，抛 {@code AI_SERVICE_UNAVAILABLE}（HTTP 503），宁可拒绝
     * 也不放行未计数的请求去击穿模型服务。限流异常本身在 catch 中原样透传，
     * 不会被下面的兜底 catch 误判为依赖不可用。</p>
     */
    public void check(Long userId) {
        // 取统一时钟的当前时刻，作为分钟桶与日桶的计算基准。
        Instant now = clock.instant();
        // 分钟桶键：以 epoch 分钟数作为后缀，同一分钟内的请求落到同一个计数器。
        String minuteKey = "ai:limit:minute:" + userId + ":" + (now.getEpochSecond() / 60);
        // 日键：按上海时区的自然日生成，便于与每日配额口径对齐。
        String dayKey = "ai:limit:day:" + userId + ":"
                + now.atZone(BUSINESS_ZONE).toLocalDate().format(DAY_FORMAT);
        // 开始执行 Redis 计数，限流命中与 Redis 故障需要区分处理。
        try {
            // 对当前分钟的计数键自增 1，得到本分钟累计请求数。
            Long minuteCount = redisTemplate.opsForValue().increment(minuteKey);
            // 首次自增（计数为 1）时初始化分钟键的过期时间。
            if (minuteCount != null && minuteCount == 1L) {
                // 只在首次自增（计数为 1）时设置过期，避免每次请求都重置 TTL。
                redisTemplate.expire(minuteKey, Duration.ofMinutes(2));
            }
            // 超过每分钟上限则直接拒绝本次请求。
            if (minuteCount != null && minuteCount > properties.getPerMinute()) {
                // 抛出限流异常，业务码对应 HTTP 429。
                throw rateLimited();
            }
            // 对当前上海自然日的计数键自增 1，得到今日累计请求数。
            Long dayCount = redisTemplate.opsForValue().increment(dayKey);
            // 首次自增（计数为 1）时初始化日键的过期时间。
            if (dayCount != null && dayCount == 1L) {
                // 日键保留 2 天，覆盖跨日边界后再由 Redis 自然淘汰。
                redisTemplate.expire(dayKey, Duration.ofDays(2));
            }
            // 超过每日上限则直接拒绝本次请求。
            if (dayCount != null && dayCount > properties.getPerDay()) {
                // 抛出限流异常，业务码对应 HTTP 429。
                throw rateLimited();
            }
        } catch (BizException exception) {
            // 限流命中属于正常业务拒绝，必须原样透传，不能降级成 503。
            throw exception;
        } catch (Exception exception) {
            // Redis 异常时 fail-closed：记录异常类型（不记录敏感信息）并返回 AI 服务不可用。
            log.error("AI rate limiter unavailable, fail-closed: {}", exception.getClass().getSimpleName());
            // 统一转换为 AI 服务不可用异常（HTTP 503），避免放行未计数请求。
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getMessage()
            );
        }
    }

    /** 构造限流命中异常，统一提示语，业务码对应 HTTP 429。 */
    private static BizException rateLimited() {
        // 用统一限流错误码和提示语构造业务异常。
        return new BizException(
                ErrorCode.RATE_LIMITED.getCode(),
                "AI 助手请求过于频繁，请稍后再试"
        );
    }
}

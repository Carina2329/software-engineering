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

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final StringRedisTemplate redisTemplate;
    private final AiProperties properties;
    private final Clock clock;

    public void check(Long userId) {
        Instant now = clock.instant();
        String minuteKey = "ai:limit:minute:" + userId + ":" + (now.getEpochSecond() / 60);
        String dayKey = "ai:limit:day:" + userId + ":"
                + now.atZone(BUSINESS_ZONE).toLocalDate().format(DAY_FORMAT);
        try {
            Long minuteCount = redisTemplate.opsForValue().increment(minuteKey);
            if (minuteCount != null && minuteCount == 1L) {
                redisTemplate.expire(minuteKey, Duration.ofMinutes(2));
            }
            if (minuteCount != null && minuteCount > properties.getPerMinute()) {
                throw rateLimited();
            }
            Long dayCount = redisTemplate.opsForValue().increment(dayKey);
            if (dayCount != null && dayCount == 1L) {
                redisTemplate.expire(dayKey, Duration.ofDays(2));
            }
            if (dayCount != null && dayCount > properties.getPerDay()) {
                throw rateLimited();
            }
        } catch (BizException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("AI rate limiter unavailable, fail-closed: {}", exception.getClass().getSimpleName());
            throw new BizException(
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                    ErrorCode.AI_SERVICE_UNAVAILABLE.getMessage()
            );
        }
    }

    private static BizException rateLimited() {
        return new BizException(
                ErrorCode.RATE_LIMITED.getCode(),
                "AI 助手请求过于频繁，请稍后再试"
        );
    }
}

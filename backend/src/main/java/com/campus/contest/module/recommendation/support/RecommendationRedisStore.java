package com.campus.contest.module.recommendation.support;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * 实时推荐的全部 Redis 键访问入口。
 *
 * 键口径冻结在 recommendation-contract：上报状态、偏好计数桶和最近浏览系列。
 * Redis 不可用时统一按推荐链路依赖不可用处理，不影响普通竞赛浏览接口。
 */
@Component
@RequiredArgsConstructor
public class RecommendationRedisStore {

    public static final Duration INGEST_TTL = Duration.ofDays(7);
    public static final Duration LAST_CONTEST_TTL = Duration.ofDays(7);

    private static final String INGEST_PREFIX = "rec:ingest:event:";
    private static final String USER_PREFIX = "rec:user:";
    private static final String CATEGORY_SEGMENT = ":cat:";
    private static final String LAST_CONTEST_SEGMENT = ":last_contest";
    private static final String PENDING = "pending";
    private static final String SENT = "sent";

    private final StringRedisTemplate redisTemplate;

    /**
     * 返回 pending 表示允许继续投递，返回 sent 表示该 event_id 已成功投递。
     */
    public IngestState beginIngest(String eventId) {
        String key = INGEST_PREFIX + eventId;
        try {
            Boolean created = redisTemplate.opsForValue()
                    .setIfAbsent(key, PENDING, INGEST_TTL);
            if (Boolean.TRUE.equals(created)) {
                return IngestState.PENDING;
            }
            return SENT.equals(redisTemplate.opsForValue().get(key))
                    ? IngestState.SENT
                    : IngestState.PENDING;
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    public void markSent(String eventId) {
        try {
            redisTemplate.opsForValue()
                    .set(INGEST_PREFIX + eventId, SENT, INGEST_TTL);
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    public void markLastContest(Long userId, Long contestId) {
        try {
            redisTemplate.opsForValue().set(
                    lastContestKey(userId),
                    String.valueOf(contestId),
                    LAST_CONTEST_TTL
            );
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    public Optional<Long> lastContest(Long userId) {
        try {
            String value = redisTemplate.opsForValue().get(lastContestKey(userId));
            if (value == null || value.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(Long.valueOf(value.trim()));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    /**
     * 读取指定分类的 5 分钟桶，field 为窗口起点的 UTC epoch 秒字符串。
     */
    public Map<Object, Object> categoryBuckets(Long userId, String category) {
        try {
            return redisTemplate.opsForHash().entries(categoryKey(userId, category));
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    private String lastContestKey(Long userId) {
        return USER_PREFIX + userId + LAST_CONTEST_SEGMENT;
    }

    private String categoryKey(Long userId, String category) {
        return USER_PREFIX + userId + CATEGORY_SEGMENT + category;
    }

    private BizException unavailable(RuntimeException cause) {
        BizException exception = new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }

    public enum IngestState {
        PENDING,
        SENT
    }
}

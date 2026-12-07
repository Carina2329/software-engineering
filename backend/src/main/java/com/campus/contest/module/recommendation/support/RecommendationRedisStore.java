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
 *
 * <p>这里只由 Spring Boot 后端读写 {@code rec:ingest:*}、{@code rec:user:*} 键；
 * Flink 作业使用独立的 {@code rec:flink:dedup:*} 键做消费侧去重。上报层和消费层
 * 故意不共用去重键，防止上游先写状态后把正常消费误判成重复事件。</p>
 */
@Component
@RequiredArgsConstructor
public class RecommendationRedisStore {

    /** 上报状态保留 7 天，覆盖第一版行为特征的时间范围。 */
    public static final Duration INGEST_TTL = Duration.ofDays(7);
    /** 最近浏览系列只用于短期排除，与行为特征保持相同的 7 天有效期。 */
    public static final Duration LAST_CONTEST_TTL = Duration.ofDays(7);

    private static final String INGEST_PREFIX = "rec:ingest:event:";
    private static final String USER_PREFIX = "rec:user:";
    private static final String CATEGORY_SEGMENT = ":cat:";
    private static final String LAST_CONTEST_SEGMENT = ":last_contest";
    private static final String PENDING = "pending";
    private static final String SENT = "sent";

    private final StringRedisTemplate redisTemplate;

    /**
     * 读取或首次创建某次浏览的上报状态。
     *
     * <p>使用 Redis {@code SET NX}：键不存在时写入 pending，并允许本次调用继续
     * 投递 Kafka；键已存在且值为 sent 时表示此前已经成功投递；键存在但值为
     * pending 时允许重试，因为上一次请求可能死在 Kafka ACK 之前。</p>
     *
     * <p>pending 状态不是严格的“不丢不重”保证：如果 Kafka 已接收但客户端在
     * sent 标记前断开，重试仍会再次发送，由 Flink 消费侧去重兜底。</p>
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

    /**
     * 把已经收到 Kafka ACK 的事件标记为 sent。
     *
     * <p>该写入失败时当前 HTTP 请求仍会失败并保持 pending；Kafka 中可能已经有
     * 一条正常事件，后续重试可能产生重复，因此 Flink 必须执行独立去重。</p>
     */
    public void markSent(String eventId) {
        try {
            redisTemplate.opsForValue()
                    .set(INGEST_PREFIX + eventId, SENT, INGEST_TTL);
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }
    }

    /**
     * 保存用户最近浏览的竞赛系列。
     *
     * <p>它是一个单值覆盖键，不参与点击次数累计。每次新的有效浏览都会覆盖旧值，
     * EP-101 只据此排除当前刚看过的系列，不影响同分类下的其他竞赛。</p>
     */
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

    /** 读取最近浏览系列；缺失或损坏都按“没有排除项”处理。 */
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
     *
     * <p>Redis 中残留的过期桶不会作为最终结果直接返回，调用方
     * {@link com.campus.contest.module.recommendation.service.PreferenceService}
     * 还会按最近 7 天区间重新过滤，避免 TTL 与实际统计窗口混淆。</p>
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

    /** Redis 连接、读写或网络异常统一转换成推荐依赖不可用。 */
    private BizException unavailable(RuntimeException cause) {
        BizException exception = new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        );
        exception.initCause(cause);
        return exception;
    }

    /** 上报层的事件处理状态，不直接暴露给前端。 */
    public enum IngestState {
        PENDING,
        SENT
    }
}

package com.campus.contest.module.recommendation.service;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestDO;
import com.campus.contest.module.contest.mapper.ContestMapper;
import com.campus.contest.module.recommendation.dto.ContestBehaviorEvent;
import com.campus.contest.module.recommendation.dto.ContestDetailViewedRequest;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore.IngestState;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class BehaviorEventService {

    public static final String EVENT_TYPE = "contest_detail_viewed";

    private static final Pattern EVENT_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern CONTEST_ID_PATTERN = Pattern.compile("^[0-9]{1,32}$");

    private final CurrentUserProvider currentUserProvider;
    private final ContestMapper contestMapper;
    private final RecommendationRedisStore redisStore;
    private final BehaviorEventPublisher publisher;
    private final Clock clock;

    public void recordContestDetailViewed(ContestDetailViewedRequest request) {
        Long userId = currentUserProvider.requireUserId();
        String eventId = requireEventId(request.getEventId());
        Long contestId = requireContestId(request.getContestId());
        ContestDO contest = contestMapper.selectById(contestId);
        if (contest == null) {
            throw new BizException(
                    ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                    "竞赛不存在或对当前用户不可见"
            );
        }
        if (redisStore.beginIngest(eventId) == IngestState.SENT) {
            return;
        }

        publisher.publish(userId, new ContestBehaviorEvent(
                eventId,
                EVENT_TYPE,
                String.valueOf(userId),
                String.valueOf(contestId),
                contest.getCategory(),
                trimToNull(request.getClientTs()),
                OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
        ));

        redisStore.markSent(eventId);
        redisStore.markLastContest(userId, contestId);
    }

    private String requireEventId(String value) {
        String normalized = trimToNull(value);
        if (normalized == null || !EVENT_ID_PATTERN.matcher(normalized).matches()) {
            throw new BizException(
                    ErrorCode.INVALID_PARAM.getCode(),
                    "event_id 必须为 1-64 位字母、数字、下划线或短横线"
            );
        }
        return normalized;
    }

    private Long requireContestId(String value) {
        String normalized = trimToNull(value);
        if (normalized == null || !CONTEST_ID_PATTERN.matcher(normalized).matches()) {
            throw new BizException(ErrorCode.INVALID_PARAM.getCode(), "contest_id 必须为数字字符串");
        }
        return Long.valueOf(normalized);
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

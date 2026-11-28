package com.campus.contest.module.recommendation.service;

import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * 从 Redis 5 分钟桶读取最近 7 天偏好。
 *
 * 只统计启用且未删除的分类；桶 field 为窗口起点的 UTC epoch 秒字符串，
 * 读取区间为 [当前时间 - 7 天, 当前时间]，未来桶忽略。
 */
@Service
@RequiredArgsConstructor
public class PreferenceService {

    public static final String CATEGORY_DICTIONARY = "CONTEST_CATEGORY";

    private static final long WINDOW_SECONDS = Duration.ofDays(7).toSeconds();

    private final DictionaryQueryService dictionaryQueryService;
    private final RecommendationRedisStore redisStore;
    private final Clock clock;

    public Optional<Preference> currentPreference(Long userId) {
        long nowEpochSecond = clock.instant().getEpochSecond();
        long windowStartSecond = nowEpochSecond - WINDOW_SECONDS;
        Preference top = null;
        for (DictionaryItem category
                : dictionaryQueryService.listEnabledItems(CATEGORY_DICTIONARY)) {
            long viewCount = sumWindow(
                    redisStore.categoryBuckets(userId, category.code()),
                    windowStartSecond,
                    nowEpochSecond
            );
            if (viewCount <= 0) {
                continue;
            }
            Preference candidate = new Preference(category.code(), category.name(), viewCount);
            if (top == null || isPreferred(candidate, top)) {
                top = candidate;
            }
        }
        return Optional.ofNullable(top);
    }

    private boolean isPreferred(Preference candidate, Preference current) {
        if (candidate.viewCount() != current.viewCount()) {
            return candidate.viewCount() > current.viewCount();
        }
        return candidate.category().compareTo(current.category()) < 0;
    }

    private long sumWindow(Map<Object, Object> buckets, long from, long to) {
        long total = 0;
        for (Map.Entry<Object, Object> entry : buckets.entrySet()) {
            Long field = parseLong(entry.getKey());
            if (field == null || field < from || field > to) {
                continue;
            }
            Long value = parseLong(entry.getValue());
            if (value != null && value > 0) {
                total += value;
            }
        }
        return total;
    }

    private Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.toString().trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    public record Preference(String category, String categoryName, long viewCount) {
    }
}

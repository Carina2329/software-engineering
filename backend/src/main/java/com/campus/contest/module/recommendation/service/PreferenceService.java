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
 *
 * <p>Flink 写 Redis 的 TTL 只是兜底清理，不能代替这里的时间窗口过滤。即使
 * Redis 中意外残留超过 7 天的桶，或者出现了未来时间桶，也不会污染当前偏好。</p>
 */
@Service
@RequiredArgsConstructor
public class PreferenceService {

    public static final String CATEGORY_DICTIONARY = "CONTEST_CATEGORY";

    private static final long WINDOW_SECONDS = Duration.ofDays(7).toSeconds();

    private final DictionaryQueryService dictionaryQueryService;
    private final RecommendationRedisStore redisStore;
    private final Clock clock;

    /**
     * 计算当前用户最突出的有效偏好。
     *
     * <p>只遍历字典中处于启用状态的分类，因此已停用或已删除分类即使 Redis
     * 仍有历史计数，也不会被继续推荐。浏览次数必须大于 0 才算有效偏好。</p>
     *
     * @return 有有效浏览数据时返回排名第一的分类，否则为空
     */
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

    /**
     * 判断候选分类是否应替换当前第一名。
     *
     * <p>先比较浏览次数降序；次数相同时按分类字典值升序。后一个规则看似简单，
     * 但能确保相同 Redis 数据每次查询得到稳定结果，而不是依赖 Map 遍历顺序。</p>
     */
    private boolean isPreferred(Preference candidate, Preference current) {
        if (candidate.viewCount() != current.viewCount()) {
            return candidate.viewCount() > current.viewCount();
        }
        return candidate.category().compareTo(current.category()) < 0;
    }

    /**
     * 汇总一个分类在指定闭区间内的所有已完成窗口桶。
     *
     * <p>键或值损坏时跳过单个桶，而不是让整个推荐接口失败；Redis 整体不可用时
     * 仍由 Store 抛出依赖不可用错误。字典值中的负数也不会被计入偏好。</p>
     */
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

    /** 将 Redis 字符串安全转换为 long；非法 field/value 返回 null 并跳过。 */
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

    /** 最终参与推荐查询的唯一分类偏好。 */
    public record Preference(String category, String categoryName, long viewCount) {
    }
}

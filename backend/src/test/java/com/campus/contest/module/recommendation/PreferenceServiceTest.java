package com.campus.contest.module.recommendation;

import com.campus.contest.module.recommendation.service.PreferenceService;
import com.campus.contest.module.recommendation.service.PreferenceService.Preference;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreferenceServiceTest {

    private static final Long USER_ID = 21L;
    private static final long NOW_EPOCH_SECOND = 1_796_000_000L;
    private static final long ONE_DAY_SECONDS = 86_400L;

    @Mock
    private DictionaryQueryService dictionaryQueryService;
    @Mock
    private RecommendationRedisStore redisStore;

    private PreferenceService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.ofEpochSecond(NOW_EPOCH_SECOND), ZoneId.of("UTC"));
        service = new PreferenceService(dictionaryQueryService, redisStore, clock);
    }

    @Test
    @DisplayName("只统计最近 7 天桶，忽略过期桶和未来桶，返回浏览次数最多的分类")
    void sumsOnlyRecentWindow() {
        when(dictionaryQueryService.listEnabledItems("CONTEST_CATEGORY")).thenReturn(List.of(
                category("MATH_MODELING", "数学建模类"),
                category("PROGRAMMING", "程序设计类")
        ));
        Map<Object, Object> math = new LinkedHashMap<>();
        math.put(String.valueOf(NOW_EPOCH_SECOND - 600), "3");
        math.put(String.valueOf(NOW_EPOCH_SECOND - 8 * ONE_DAY_SECONDS), "50");
        math.put(String.valueOf(NOW_EPOCH_SECOND + 600), "40");
        when(redisStore.categoryBuckets(USER_ID, "MATH_MODELING")).thenReturn(math);
        when(redisStore.categoryBuckets(USER_ID, "PROGRAMMING")).thenReturn(
                Map.of(String.valueOf(NOW_EPOCH_SECOND - 300), "4")
        );

        Optional<Preference> result = service.currentPreference(USER_ID);

        assertThat(result).contains(new Preference("PROGRAMMING", "程序设计类", 4L));
    }

    @Test
    @DisplayName("浏览次数并列时按 category 字典值升序")
    void tieBreaksByCategoryCode() {
        when(dictionaryQueryService.listEnabledItems("CONTEST_CATEGORY")).thenReturn(List.of(
                category("PROGRAMMING", "程序设计类"),
                category("MATH_MODELING", "数学建模类")
        ));
        when(redisStore.categoryBuckets(USER_ID, "PROGRAMMING")).thenReturn(
                Map.of(String.valueOf(NOW_EPOCH_SECOND), "2")
        );
        when(redisStore.categoryBuckets(USER_ID, "MATH_MODELING")).thenReturn(
                Map.of(String.valueOf(NOW_EPOCH_SECOND), "2")
        );

        assertThat(service.currentPreference(USER_ID))
                .contains(new Preference("MATH_MODELING", "数学建模类", 2L));
    }

    @Test
    @DisplayName("停用分类不出现在字典中时不生成偏好")
    void disabledCategoryIsIgnored() {
        when(dictionaryQueryService.listEnabledItems("CONTEST_CATEGORY"))
                .thenReturn(List.of(category("MATH_MODELING", "数学建模类")));
        when(redisStore.categoryBuckets(USER_ID, "MATH_MODELING")).thenReturn(
                Map.of(String.valueOf(NOW_EPOCH_SECOND), "0")
        );

        assertThat(service.currentPreference(USER_ID)).isEmpty();
    }

    @Test
    @DisplayName("没有可用计数时按无有效偏好处理")
    void emptyBucketsMeanNoPreference() {
        when(dictionaryQueryService.listEnabledItems("CONTEST_CATEGORY"))
                .thenReturn(List.of(category("MATH_MODELING", "数学建模类")));
        when(redisStore.categoryBuckets(USER_ID, "MATH_MODELING")).thenReturn(Map.of());

        assertThat(service.currentPreference(USER_ID)).isEmpty();
    }

    private DictionaryItem category(String code, String name) {
        return new DictionaryItem("1", code, name, 10);
    }
}

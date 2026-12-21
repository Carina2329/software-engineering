package com.campus.contest.module.recommendation;

import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.recommendation.dto.RecommendationCandidateRow;
import com.campus.contest.module.recommendation.mapper.RecommendationCandidateMapper;
import com.campus.contest.module.recommendation.service.PreferenceService;
import com.campus.contest.module.recommendation.service.PreferenceService.Preference;
import com.campus.contest.module.recommendation.service.RecommendationService;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.recommendation.vo.RecommendationItemVO;
import com.campus.contest.module.recommendation.vo.RecommendationVO;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecommendationServiceTest {

    private static final Long USER_ID = 21L;
    private static final Long SCHOOL_ID = 10L;
    private static final Long EXCLUDED_CONTEST_ID = 33L;

    @Mock
    private RecommendationCandidateMapper candidateMapper;
    @Mock
    private PreferenceService preferenceService;
    @Mock
    private RecommendationRedisStore redisStore;
    @Mock
    private OrganizationScopeService organizationScopeService;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private OrganizationMapper organizationMapper;
    @Mock
    private CurrentUserProvider currentUserProvider;

    private RecommendationService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-11-28T12:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );
        service = new RecommendationService(
                candidateMapper,
                preferenceService,
                redisStore,
                organizationScopeService,
                userMapper,
                organizationMapper,
                currentUserProvider,
                clock
        );
        when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
    }

    @Test
    @DisplayName("EP-101 无有效偏好时不查询候选并返回空推荐")
    void noPreferenceReturnsEmpty() {
        when(preferenceService.currentPreference(USER_ID)).thenReturn(Optional.empty());

        RecommendationVO result = service.currentRecommendations();

        assertThat(result.preferredCategory()).isNull();
        assertThat(result.recommendations()).isEmpty();
        assertThat(result.generatedAt().toString()).isEqualTo("2026-11-28T20:00+08:00");
        verify(candidateMapper, never()).selectCandidates(
                any(), any(), any(), anyInt(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("EP-101 有偏好时按分类召回最多 3 条并映射展示字段")
    void preferenceProducesRecommendations() {
        when(preferenceService.currentPreference(USER_ID))
                .thenReturn(Optional.of(new Preference("PROGRAMMING", "程序设计类", 5L)));
        stubViewer();
        when(redisStore.lastContest(USER_ID)).thenReturn(Optional.of(EXCLUDED_CONTEST_ID));
        when(candidateMapper.selectCandidates(
                eq("PROGRAMMING"),
                eq(EXCLUDED_CONTEST_ID),
                eq(LocalDateTime.of(2026, 11, 28, 20, 0)),
                eq(3),
                eq(SCHOOL_ID),
                eq("510000"),
                eq(List.of(7L)),
                eq(USER_ID),
                eq("S001")
        )).thenReturn(List.of(candidate()));

        RecommendationVO result = service.currentRecommendations();

        assertThat(result.preferredCategory().category()).isEqualTo("PROGRAMMING");
        assertThat(result.preferredCategory().categoryName()).isEqualTo("程序设计类");
        assertThat(result.preferredCategory().viewCount()).isEqualTo(5L);
        assertThat(result.recommendations()).hasSize(1);
        RecommendationItemVO item = result.recommendations().get(0);
        assertThat(item.editionId()).isEqualTo("501");
        assertThat(item.editionName()).isEqualTo("2026 年程序设计校赛");
        assertThat(item.contestId()).isEqualTo("44");
        assertThat(item.contestName()).isEqualTo("程序设计竞赛");
        assertThat(item.category()).isEqualTo("PROGRAMMING");
        assertThat(item.registerDeadline().toString()).isEqualTo("2026-12-05T23:59:59+08:00");
        assertThat(item.registrationOpen()).isTrue();
        assertThat(item.preliminarilyEligible()).isTrue();
    }

    @Test
    @DisplayName("EP-101 最近浏览键不存在时不做额外排除")
    void missingLastContestDoesNotExclude() {
        when(preferenceService.currentPreference(USER_ID))
                .thenReturn(Optional.of(new Preference("PROGRAMMING", "程序设计类", 1L)));
        stubViewer();
        when(redisStore.lastContest(USER_ID)).thenReturn(Optional.empty());
        when(candidateMapper.selectCandidates(
                any(), any(), any(), anyInt(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());

        RecommendationVO result = service.currentRecommendations();

        verify(candidateMapper).selectCandidates(
                eq("PROGRAMMING"),
                eq(null),
                any(),
                eq(3),
                eq(SCHOOL_ID),
                eq("510000"),
                eq(List.of(7L)),
                eq(USER_ID),
                eq("S001")
        );
        assertThat(result.preferredCategory()).isNotNull();
        assertThat(result.recommendations()).isEmpty();
    }

    private void stubViewer() {
        SysUserDO user = new SysUserDO();
        user.setId(USER_ID);
        user.setSchoolId(SCHOOL_ID);
        user.setStudentNo("S001");
        when(userMapper.selectById(USER_ID)).thenReturn(user);

        OrganizationDO school = new OrganizationDO();
        school.setId(SCHOOL_ID);
        school.setOrgType("SCHOOL");
        school.setStatus(1);
        school.setDeleted(0);
        school.setProvinceCode("510000");
        when(organizationMapper.selectById(SCHOOL_ID)).thenReturn(school);

        when(organizationScopeService.loadRequired(USER_ID))
                .thenReturn(new EffectiveScope(false, Set.of(), Set.of(), Set.of(7L)));
    }

    private RecommendationCandidateRow candidate() {
        return new RecommendationCandidateRow(
                501L,
                44L,
                "2026 年程序设计校赛",
                "程序设计竞赛",
                "PROGRAMMING_CONTEST",
                "SCHOOL",
                "PROGRAMMING",
                LocalDateTime.of(2026, 12, 5, 23, 59, 59)
        );
    }
}

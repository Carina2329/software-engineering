package com.campus.contest.module.recommendation.service;

import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.recommendation.dto.RecommendationCandidateRow;
import com.campus.contest.module.recommendation.mapper.RecommendationCandidateMapper;
import com.campus.contest.module.recommendation.service.PreferenceService.Preference;
import com.campus.contest.module.recommendation.support.RecommendationRedisStore;
import com.campus.contest.module.recommendation.vo.PreferredCategoryVO;
import com.campus.contest.module.recommendation.vo.RecommendationItemVO;
import com.campus.contest.module.recommendation.vo.RecommendationVO;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecommendationService {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private static final int MAX_RESULTS = 3;

    private final RecommendationCandidateMapper candidateMapper;
    private final PreferenceService preferenceService;
    private final RecommendationRedisStore redisStore;
    private final OrganizationScopeService organizationScopeService;
    private final SysUserMapper userMapper;
    private final OrganizationMapper organizationMapper;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public RecommendationVO currentRecommendations() {
        Long userId = currentUserProvider.requireUserId();
        OffsetDateTime generatedAt = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);

        Optional<Preference> preferred = preferenceService.currentPreference(userId);
        if (preferred.isEmpty()) {
            return new RecommendationVO(null, List.of(), generatedAt);
        }

        Preference preference = preferred.get();
        ViewerContext viewer = viewerContext(userId);
        Long excludedContestId = redisStore.lastContest(userId).orElse(null);
        List<RecommendationCandidateRow> candidates = candidateMapper.selectCandidates(
                preference.category(),
                excludedContestId,
                LocalDateTime.now(clock),
                MAX_RESULTS,
                viewer.schoolId(),
                viewer.provinceCode(),
                viewer.eventIds(),
                userId,
                viewer.studentNo()
        );

        PreferredCategoryVO preferredCategory = new PreferredCategoryVO(
                preference.category(),
                preference.categoryName(),
                preference.viewCount(),
                "最近 7 天浏览" + preference.categoryName() + "竞赛 " + preference.viewCount() + " 次"
        );
        List<RecommendationItemVO> recommendations = candidates.stream()
                .map(row -> toItem(row, preference))
                .toList();
        return new RecommendationVO(preferredCategory, recommendations, generatedAt);
    }

    private RecommendationItemVO toItem(RecommendationCandidateRow row, Preference preference) {
        return new RecommendationItemVO(
                String.valueOf(row.editionId()),
                row.editionName(),
                String.valueOf(row.contestId()),
                row.contestName(),
                row.seriesCode(),
                row.level(),
                preference.category(),
                preference.categoryName(),
                row.registerDeadline().atZone(BUSINESS_ZONE).toOffsetDateTime(),
                true,
                true,
                "与你最近关注的" + preference.categoryName() + "同类，且当前开放报名"
        );
    }

    private ViewerContext viewerContext(Long userId) {
        SysUserDO user = userMapper.selectById(userId);
        String studentNo = null;
        Long schoolId = null;
        String provinceCode = null;
        if (user != null) {
            studentNo = trimToNull(user.getStudentNo());
            OrganizationDO school = activeSchool(user.getSchoolId());
            if (school != null) {
                schoolId = school.getId();
                provinceCode = trimToNull(school.getProvinceCode());
            }
        }
        EffectiveScope scope = organizationScopeService.loadRequired(userId);
        return new ViewerContext(
                schoolId,
                provinceCode,
                new ArrayList<>(scope.eventIds()),
                studentNo
        );
    }

    private OrganizationDO activeSchool(Long schoolId) {
        OrganizationDO school = schoolId == null ? null : organizationMapper.selectById(schoolId);
        return school != null
                && Integer.valueOf(1).equals(school.getStatus())
                && !Integer.valueOf(1).equals(school.getDeleted())
                && "SCHOOL".equals(school.getOrgType())
                ? school
                : null;
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private record ViewerContext(
            Long schoolId,
            String provinceCode,
            List<Long> eventIds,
            String studentNo
    ) {
    }
}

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

/**
 * 组合实时行为特征和 MySQL 业务事实，生成竞赛中心推荐结果。
 *
 * <p>Redis 只负责回答“学生最近偏好哪个分类”，MySQL 负责回答“哪些届次真实存在、
 * 当前开放报名并初步符合资格”。两层职责不能混用，也不能因为兴趣排序放宽
 * 可见性或报名资格。</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecommendationService {

    /** MySQL 中的报名时间按上海业务时区解释，输出时保留明确偏移量。 */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    /** 产品口径固定最多展示 3 条，不用低质量候选补足数量。 */
    private static final int MAX_RESULTS = 3;

    private final RecommendationCandidateMapper candidateMapper;
    private final PreferenceService preferenceService;
    private final RecommendationRedisStore redisStore;
    private final OrganizationScopeService organizationScopeService;
    private final SysUserMapper userMapper;
    private final OrganizationMapper organizationMapper;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    /**
     * 查询当前用户此刻可展示的推荐。
     *
     * <p>步骤刻意保持为：读取偏好 → 构造当前用户可见范围 → 排除最近浏览系列
     * → 在 MySQL 中筛选候选 → 转换响应。没有偏好时直接返回空结果，不扫描候选，
     * 也不生成默认分类。</p>
     */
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

    /**
     * 将候选行转换为接口对象。
     *
     * <p>{@code registration_open} 和 {@code preliminarily_eligible} 是 true，
     * 因为候选 SQL 已经完成当前阶段可判断的过滤。它们不是最终报名结论；正式
     * 报名仍会重新校验队伍、成员、学校名额、资格名单等完整条件。</p>
     */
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

    /**
     * 加载候选查询需要的当前用户上下文。
     *
     * <p>学校和组织范围全部由服务端查询。学校必须处于启用且未删除状态，
     * UNLISTED 届次则使用组织范围服务返回的事件 ID 集合，前端无法自行指定。</p>
     */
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

    /** 只接受有效学校组织，避免历史用户数据把无效学校带入权限 SQL。 */
    private OrganizationDO activeSchool(Long schoolId) {
        OrganizationDO school = schoolId == null ? null : organizationMapper.selectById(schoolId);
        return school != null
                && Integer.valueOf(1).equals(school.getStatus())
                && !Integer.valueOf(1).equals(school.getDeleted())
                && "SCHOOL".equals(school.getOrgType())
                ? school
                : null;
    }

    /** 字符串空值归一化，防止仅含空格的学号参与资格匹配。 */
    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 候选 SQL 所需的只读用户权限快照。 */
    private record ViewerContext(
            Long schoolId,
            String provinceCode,
            List<Long> eventIds,
            String studentNo
    ) {
    }
}

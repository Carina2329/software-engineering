package com.campus.contest.module.ai.tool;

import com.campus.contest.ai.support.UserTimeText;
import com.campus.contest.common.BizException;
import com.campus.contest.module.ai.service.EditionRuleFacts;
import com.campus.contest.module.ai.service.EligibilityVerdict;
import com.campus.contest.module.ai.service.EligibilityVerdictBuilder;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.model.RegistrationCheckMode;
import com.campus.contest.module.team.support.model.RegistrationEligibilityContext;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import com.campus.contest.module.team.support.service.RegistrationEligibilityService;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资格预检工具。复用 RegistrationEligibilityService.checkCanRegister，
 * 返回的 verdict 由 EligibilityVerdictBuilder 生成，不交给模型。
 *
 * <p>除资格结论外，还带出本届报名条件（人数、跨校、学校认证、截止、名额），
 * 让「我们队能不能报名」「3 个人够不够」这类问题能落到具体条件上。</p>
 *
 * <p>问题明确问的是截止/补报时，先判截止，不拿队伍状态这类无关原因作答。</p>
 */
@Component
@RequiredArgsConstructor
public class CheckCanRegisterTool implements AiTool {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int EDITION_REGISTERING = 1;
    private static final int MAX_TEAM_SIZE = 5;
    private static final List<String> DEADLINE_WORDS = List.of(
            "截止", "补报", "补填", "过期", "错过", "截止后"
    );

    private final CurrentUserProvider currentUserProvider;
    private final AiTeamResolver teamResolver;
    private final RegistrationEligibilityService eligibilityService;
    private final EligibilityVerdictBuilder verdictBuilder;
    private final ContestEditionMapper editionMapper;
    private final SysUserMapper userMapper;
    private final RegistrationSupportMapper supportMapper;
    private final Clock clock;

    @Override
    public String name() {
        return "checkCanRegister";
    }

    @Override
    public ToolResult execute(ToolRequest request) {
        Long userId = currentUserProvider.requireUserId();
        Map<String, Object> facts = new LinkedHashMap<>();
        String asOf = OffsetDateTime.now(clock.withZone(BUSINESS_ZONE)).toString();
        if (request.editionId() == null) {
            return result(facts, new RegistrationEligibilityResult(
                    false, "NEED_EDITION", "请先指定要查询的比赛届次",
                    null, null, null, null, null
            ), null, asOf);
        }
        ContestEditionDO edition = loadEdition(request.editionId());
        EditionRuleFacts rule = ruleFacts(edition, userId, null);
        if (asksDeadline(request.message()) && deadlinePassed(edition)) {
            // 用户问的就是「截止后还能不能补报」，直接给截止结论；
            // 此时队伍状态之类的阻塞原因与问题无关，不能拿来当答案。
            facts.put("edition_id", request.editionId());
            return result(facts, new RegistrationEligibilityResult(
                    false,
                    EligibilityVerdictBuilder.STATE_DEADLINE_PASSED,
                    "报名已于 " + deadlineText(edition) + " 截止",
                    null, null, null, null, null
            ), rule, asOf);
        }
        AiTeamResolver.Resolution resolution = teamResolver.resolve(
                userId,
                request.editionId(),
                request.teamId()
        );
        if (resolution.status() != AiTeamResolver.Status.FOUND) {
            String state = switch (resolution.status()) {
                case NOT_FOUND -> "NO_TEAM";
                case AMBIGUOUS -> "TEAM_AMBIGUOUS";
                case FORBIDDEN -> "NOT_VISIBLE";
                default -> "CHECK_FAILED";
            };
            return result(facts, new RegistrationEligibilityResult(
                    false, state, resolution.message(),
                    null, null, null, null, null
            ), rule, asOf);
        }
        facts.put("team_id", resolution.team().getId());
        facts.put("team_name", resolution.team().getTeamName());
        facts.put("edition_id", request.editionId());
        rule = ruleFacts(edition, userId, memberCount(resolution.team().getId()));
        try {
            RegistrationEligibilityResult eligibility = eligibilityService.checkCanRegister(
                    new RegistrationEligibilityContext(
                            resolution.team().getId(),
                            request.editionId(),
                            null,
                            RegistrationCheckMode.SUBMIT
                    )
            );
            return result(facts, eligibility, rule, asOf);
        } catch (BizException exception) {
            return result(facts, new RegistrationEligibilityResult(
                    false,
                    "CHECK_FAILED",
                    exception.getMessage(),
                    null, null, null, null, null
            ), rule, asOf);
        }
    }

    private ToolResult result(
            Map<String, Object> facts,
            RegistrationEligibilityResult eligibility,
            EditionRuleFacts rule,
            String asOf
    ) {
        EligibilityVerdict verdict = verdictBuilder.build(eligibility, rule, asOf);
        facts.putAll(verdictBuilder.facts(verdict));
        facts.put(EligibilityVerdictBuilder.FACT_REGISTER_REASON, eligibility.reason());
        if (rule != null) {
            // 人数/跨校/报名开关直接给到 facts，模型与前端都不必再取一次届次。
            facts.putIfAbsent(EligibilityVerdictBuilder.FACT_MIN_TEAM_SIZE, rule.minTeamSize());
            facts.putIfAbsent(EligibilityVerdictBuilder.FACT_MAX_TEAM_SIZE, rule.maxTeamSize());
            facts.put(EligibilityVerdictBuilder.FACT_CROSS_SCHOOL, rule.crossSchoolAllowed());
            facts.put(EligibilityVerdictBuilder.FACT_REGISTRATION_OPEN, rule.registrationOpen());
        }
        facts.put("school_quota_id", eligibility.quotaId());
        facts.put("school_quota_school_id", eligibility.quotaSchoolId());
        facts.put("school_quota_max", eligibility.maxTeams());
        facts.put("school_quota_used", eligibility.usedTeams());
        return new ToolResult(name(), facts, verdict);
    }

    private ContestEditionDO loadEdition(Long editionId) {
        try {
            return editionMapper.selectById(editionId);
        } catch (Exception exception) {
            return null;
        }
    }

    private EditionRuleFacts ruleFacts(ContestEditionDO edition, Long userId, Integer memberCount) {
        if (edition == null) {
            return null;
        }
        Integer max = edition.getMaxTeamSize() == null
                ? MAX_TEAM_SIZE
                : Math.min(MAX_TEAM_SIZE, edition.getMaxTeamSize());
        Boolean crossSchoolAllowed = edition.getCrossSchoolTeamAllowed() == null
                ? null
                : Integer.valueOf(1).equals(edition.getCrossSchoolTeamAllowed());
        boolean open = Integer.valueOf(EDITION_REGISTERING).equals(edition.getStatus())
                && edition.getRegisterDeadline() != null
                && !LocalDateTime.now(clock).isAfter(edition.getRegisterDeadline());
        return new EditionRuleFacts(
                edition.getMinTeamSize(),
                max,
                crossSchoolAllowed,
                UserTimeText.readable(edition.getRegisterDeadline()),
                memberCount,
                schoolVerificationStatus(userId),
                open
        );
    }

    private String schoolVerificationStatus(Long userId) {
        try {
            SysUserDO user = userMapper.selectById(userId);
            return user == null ? null : user.getSchoolVerificationStatus();
        } catch (Exception exception) {
            return null;
        }
    }

    private Integer memberCount(Long teamId) {
        try {
            return supportMapper.selectActiveMembers(teamId).size();
        } catch (Exception exception) {
            return null;
        }
    }

    private boolean deadlinePassed(ContestEditionDO edition) {
        if (edition == null) {
            return false;
        }
        if (!Integer.valueOf(EDITION_REGISTERING).equals(edition.getStatus())) {
            return true;
        }
        return edition.getRegisterDeadline() != null
                && LocalDateTime.now(clock).isAfter(edition.getRegisterDeadline());
    }

    private String deadlineText(ContestEditionDO edition) {
        if (edition == null || edition.getRegisterDeadline() == null) {
            return "该届次的报名截止时间";
        }
        return UserTimeText.readable(edition.getRegisterDeadline());
    }

    private boolean asksDeadline(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        for (String word : DEADLINE_WORDS) {
            if (question.contains(word)) {
                return true;
            }
        }
        return false;
    }
}

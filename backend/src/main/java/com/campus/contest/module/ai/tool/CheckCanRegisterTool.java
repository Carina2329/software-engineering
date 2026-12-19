package com.campus.contest.module.ai.tool;

import com.campus.contest.common.BizException;
import com.campus.contest.module.ai.service.EligibilityVerdict;
import com.campus.contest.module.ai.service.EligibilityVerdictBuilder;
import com.campus.contest.module.team.support.model.RegistrationCheckMode;
import com.campus.contest.module.team.support.model.RegistrationEligibilityContext;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import com.campus.contest.module.team.support.service.RegistrationEligibilityService;
import com.campus.contest.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 资格预检工具。复用 RegistrationEligibilityService.checkCanRegister，
 * 返回的 verdict 由 EligibilityVerdictBuilder 生成，不交给模型。
 */
@Component
@RequiredArgsConstructor
public class CheckCanRegisterTool implements AiTool {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final CurrentUserProvider currentUserProvider;
    private final AiTeamResolver teamResolver;
    private final RegistrationEligibilityService eligibilityService;
    private final EligibilityVerdictBuilder verdictBuilder;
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
            ), asOf);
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
            ), asOf);
        }
        facts.put("team_id", resolution.team().getId());
        facts.put("team_name", resolution.team().getTeamName());
        facts.put("edition_id", request.editionId());
        try {
            RegistrationEligibilityResult eligibility = eligibilityService.checkCanRegister(
                    new RegistrationEligibilityContext(
                            resolution.team().getId(),
                            request.editionId(),
                            null,
                            RegistrationCheckMode.SUBMIT
                    )
            );
            return result(facts, eligibility, asOf);
        } catch (BizException exception) {
            return result(facts, new RegistrationEligibilityResult(
                    false,
                    "CHECK_FAILED",
                    exception.getMessage(),
                    null, null, null, null, null
            ), asOf);
        }
    }

    private ToolResult result(
            Map<String, Object> facts,
            RegistrationEligibilityResult eligibility,
            String asOf
    ) {
        EligibilityVerdict verdict = verdictBuilder.build(eligibility, asOf);
        facts.putAll(verdictBuilder.facts(verdict));
        facts.put(EligibilityVerdictBuilder.FACT_REGISTER_REASON, eligibility.reason());
        facts.put("school_quota_id", eligibility.quotaId());
        facts.put("school_quota_school_id", eligibility.quotaSchoolId());
        facts.put("school_quota_max", eligibility.maxTeams());
        facts.put("school_quota_used", eligibility.usedTeams());
        return new ToolResult(name(), facts, verdict);
    }
}

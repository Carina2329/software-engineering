package com.campus.contest.module.ai.tool;

import com.campus.contest.module.ai.service.EditionRuleFacts;
import com.campus.contest.module.ai.service.EligibilityVerdictBuilder;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.team.entity.TeamDO;
import com.campus.contest.module.team.support.mapper.RegistrationSupportMapper;
import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import com.campus.contest.module.team.support.service.RegistrationEligibilityService;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckCanRegisterToolTest {

    private static final Long USER_ID = 1001L;
    private static final Long EDITION_ID = 12L;

    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private AiTeamResolver teamResolver;
    @Mock
    private RegistrationEligibilityService eligibilityService;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private RegistrationSupportMapper supportMapper;

    private CheckCanRegisterTool tool;

    @BeforeEach
    void setUp() {
        tool = new CheckCanRegisterTool(
                currentUserProvider,
                teamResolver,
                eligibilityService,
                new EligibilityVerdictBuilder(),
                editionMapper,
                userMapper,
                supportMapper,
                Clock.fixed(Instant.parse("2026-12-20T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
        lenient().when(currentUserProvider.requireUserId()).thenReturn(USER_ID);
    }

    private ContestEditionDO edition(LocalDateTime deadline, int status) {
        ContestEditionDO edition = new ContestEditionDO();
        edition.setId(EDITION_ID);
        edition.setStatus(status);
        edition.setRegisterDeadline(deadline);
        edition.setMinTeamSize(3);
        edition.setMaxTeamSize(5);
        edition.setCrossSchoolTeamAllowed(0);
        return edition;
    }

    private SysUserDO verifiedUser() {
        SysUserDO user = new SysUserDO();
        user.setId(USER_ID);
        user.setSchoolId(11L);
        user.setSchoolVerificationStatus("VERIFIED");
        return user;
    }

    @Test
    void deadline_question_after_deadline_reports_deadline_instead_of_team_status() {
        // E11：报名截止后还能补报吗——不能拿「队伍状态不允许提交报名」这种无关原因作答。
        // 截止时间已过（当前时钟 2026-12-20），问的又是「截止后能否补报」。
        when(editionMapper.selectById(EDITION_ID))
                .thenReturn(edition(LocalDateTime.of(2026, 12, 1, 23, 59), 1));
        when(userMapper.selectById(USER_ID)).thenReturn(verifiedUser());

        ToolResult result = tool.execute(new ToolRequest(
                EDITION_ID, null, "报名截止后还能补报吗？"));

        assertThat(result.verdict()).isNotNull();
        assertThat(result.verdict().registerState()).isEqualTo("DEADLINE_PASSED");
        assertThat(result.verdict().headline()).contains("报名已于 2026年12月1日 23:59 截止");
        assertThat(result.facts()).containsEntry("register_deadline", "2026年12月1日 23:59");
        assertThat(String.valueOf(result.facts().get("deadline_note"))).contains("不再受理补报");
        verify(eligibilityService, never()).checkCanRegister(any());
        verify(teamResolver, never()).resolve(any(), any(), any());
    }

    @Test
    void eligibility_result_is_explained_with_edition_conditions() {
        when(editionMapper.selectById(EDITION_ID))
                .thenReturn(edition(LocalDateTime.of(2027, 1, 15, 23, 59), 1));
        when(userMapper.selectById(USER_ID)).thenReturn(verifiedUser());
        TeamDO team = new TeamDO();
        team.setId(7L);
        team.setEditionId(EDITION_ID);
        team.setTeamName("测试队");
        when(teamResolver.resolve(USER_ID, EDITION_ID, null))
                .thenReturn(new AiTeamResolver.Resolution(AiTeamResolver.Status.FOUND, team, null));
        when(supportMapper.selectActiveMembers(7L)).thenReturn(List.of());
        when(eligibilityService.checkCanRegister(any())).thenReturn(new RegistrationEligibilityResult(
                false, "MEMBERS_INVALID", "本届比赛不允许跨校组队",
                null, 11L, 2L, 5, 2));

        ToolResult result = tool.execute(new ToolRequest(EDITION_ID, null, "我们队能不能报名？"));

        assertThat(result.verdict().conditions()).isNotEmpty();
        assertThat(result.verdict().conditions())
                .anySatisfy(condition -> assertThat(condition.label()).isEqualTo("跨校组队"))
                .anySatisfy(condition -> assertThat(condition.label()).isEqualTo("学校认证"));
        Map<String, Object> facts = result.facts();
        assertThat(facts).containsEntry("min_team_size", 3);
        assertThat(facts).containsEntry("max_team_size", 5);
        assertThat(facts).containsEntry("cross_school_team_allowed", false);
    }
}

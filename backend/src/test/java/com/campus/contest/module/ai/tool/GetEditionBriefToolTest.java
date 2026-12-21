package com.campus.contest.module.ai.tool;

import com.campus.contest.common.BizException;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.mapper.ContestMilestoneMapper;
import com.campus.contest.module.contest.mapper.ContestTrackMapper;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.module.contest.vo.EditionDetailVO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.work.service.EditionWorkPolicyService;
import com.campus.contest.module.work.vo.EditionWorkPolicyVO;
import com.campus.contest.security.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 管理员查看届次速查时的名额范围校验。
 */
@ExtendWith(MockitoExtension.class)
class GetEditionBriefToolTest {

    @Mock
    private EditionService editionService;
    @Mock
    private EditionWorkPolicyService workPolicyService;
    @Mock
    private ContestAuthorizationService authorizationService;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private ContestMilestoneMapper milestoneMapper;
    @Mock
    private ContestTrackMapper trackMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private CurrentUserProvider currentUserProvider;

    private GetEditionBriefTool tool;

    @BeforeEach
    void setUp() {
        tool = new GetEditionBriefTool(
                editionService,
                workPolicyService,
                authorizationService,
                editionMapper,
                milestoneMapper,
                trackMapper,
                userMapper,
                currentUserProvider
        );
        EditionDetailVO detail = mock(EditionDetailVO.class);
        lenient().when(detail.id()).thenReturn("12");
        lenient().when(detail.schoolQuotas()).thenReturn(List.of());
        lenient().when(editionService.get(12L)).thenReturn(detail);
        lenient().when(milestoneMapper.selectList(any())).thenReturn(List.of());
        lenient().when(trackMapper.selectList(any())).thenReturn(List.of());
        EditionWorkPolicyVO policy = mock(EditionWorkPolicyVO.class);
        lenient().when(policy.materials()).thenReturn(List.of());
        lenient().when(workPolicyService.getStudentPolicy(12L)).thenReturn(policy);
        lenient().when(workPolicyService.getManagePolicy(12L)).thenReturn(policy);
    }

    @Test
    void manager_without_edition_scope_does_not_receive_all_school_quotas() {
        when(authorizationService.canManage()).thenReturn(true);
        when(editionMapper.selectById(12L)).thenReturn(new ContestEditionDO());
        doThrow(new BizException(30003, "无权管理该赛事"))
                .when(authorizationService).requireContestEventManageable(any());

        ToolResult result = tool.execute(new ToolRequest(12L, null, "查一下名额"));

        Map<String, Object> facts = result.facts();
        assertThat(facts).doesNotContainKey("school_quotas");
        Object quota = facts.get("my_school_quota");
        assertThat(quota).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) quota).get("scope")).isNotEqualTo("MANAGER");
    }

    @Test
    void manager_with_edition_scope_receives_all_school_quotas() {
        when(authorizationService.canManage()).thenReturn(true);
        when(editionMapper.selectById(12L)).thenReturn(new ContestEditionDO());

        ToolResult result = tool.execute(new ToolRequest(12L, null, "查一下名额"));

        Map<String, Object> facts = result.facts();
        assertThat(facts).containsKey("school_quotas");
        assertThat(((Map<?, ?>) facts.get("my_school_quota")).get("scope")).isEqualTo("MANAGER");
    }

    @Test
    void deadlines_are_exposed_in_user_readable_text_instead_of_iso() {
        EditionDetailVO detail = mock(EditionDetailVO.class);
        lenient().when(detail.id()).thenReturn("12");
        lenient().when(detail.schoolQuotas()).thenReturn(List.of());
        lenient().when(editionService.get(12L)).thenReturn(detail);
        lenient().when(detail.registerDeadline()).thenReturn(OffsetDateTime.of(
                2027, 1, 15, 23, 59, 0, 0, ZoneOffset.ofHours(8)));
        lenient().when(detail.workDeadline()).thenReturn(OffsetDateTime.of(
                2027, 3, 1, 23, 59, 0, 0, ZoneOffset.ofHours(8)));

        Map<String, Object> facts = tool.execute(new ToolRequest(12L, null, "报名什么时候截止")).facts();

        assertThat(facts.get("register_deadline")).isEqualTo("2027年1月15日 23:59");
        assertThat(facts.get("work_deadline")).isEqualTo("2027年3月1日 23:59");
        assertThat(String.valueOf(facts.get("register_deadline"))).doesNotContain("T").doesNotContain("+08:00");
        assertThat(facts.get("time_note")).asString().contains("北京时间");
    }
}

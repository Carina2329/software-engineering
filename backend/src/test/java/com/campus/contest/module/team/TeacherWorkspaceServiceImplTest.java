package com.campus.contest.module.team;

import com.campus.contest.module.team.mapper.TeacherWorkEditionMapper;
import com.campus.contest.module.team.mapper.TeacherWorkEditionMapper.TeacherWorkEditionRow;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.service.impl.TeacherWorkspaceServiceImpl;
import com.campus.contest.module.team.vo.TeacherWorkEditionListVO;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 教师待审批和指导届次汇总。
 *
 * <p>验证方式：JUnit 5 + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class TeacherWorkspaceServiceImplTest {

    @Mock
    private TeacherWorkEditionMapper teacherWorkEditionMapper;
    @Mock
    private TeamAuthorizationService authorizationService;

    private TeacherWorkspaceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new TeacherWorkspaceServiceImpl(
                teacherWorkEditionMapper,
                authorizationService
        );
    }

    @Test
    @DisplayName("教师工作届次按当前账号统计并保持接口顺序")
    void mapsTeacherWorkEditionSummaries() {
        when(authorizationService.currentUserId()).thenReturn(5L);
        when(teacherWorkEditionMapper.selectByTeacherId(5L)).thenReturn(List.of(
                new TeacherWorkEditionRow(
                        1L,
                        "全国大学生统计建模大赛",
                        37L,
                        "2026年A大学统计建模校赛",
                        2026,
                        1,
                        2,
                        3
                ),
                new TeacherWorkEditionRow(
                        2L,
                        "四川省软件设计大赛",
                        41L,
                        "2025年四川省软件设计赛",
                        2025,
                        5,
                        0,
                        1
                )
        ));

        TeacherWorkEditionListVO result = service.workEditions();

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).contestId()).isEqualTo("1");
        assertThat(result.items().get(0).contestName()).isEqualTo("全国大学生统计建模大赛");
        assertThat(result.items().get(0).editionId()).isEqualTo("37");
        assertThat(result.items().get(0).editionName()).isEqualTo("2026年A大学统计建模校赛");
        assertThat(result.items().get(0).editionStatus()).isEqualTo("REGISTERING");
        assertThat(result.items().get(0).pendingApprovalCount()).isEqualTo(2);
        assertThat(result.items().get(0).guidedTeamCount()).isEqualTo(3);
        assertThat(result.items().get(1).editionStatus()).isEqualTo("ARCHIVED");
        verify(authorizationService).currentUserId();
        verify(teacherWorkEditionMapper).selectByTeacherId(5L);
    }

    @Test
    @DisplayName("教师工作届次查询只统计本人待确认与当前指导队伍")
    void mapperQueryUsesCurrentTeacherAndActiveRelationsOnly() throws Exception {
        Select select = TeacherWorkEditionMapper.class
                .getMethod("selectByTeacherId", Long.class)
                .getAnnotation(Select.class);

        assertThat(select).isNotNull();
        String sql = String.join("\n", select.value());
        assertThat(sql)
                .contains("app.teacher_id = #{teacherId}")
                .contains("app.status = 'PENDING'")
                .contains("reg.status = 'PENDING_TEACHER'")
                .contains("t.current_registration_id = reg.id")
                .contains("t.status = 1")
                .contains("t.teacher_id = #{teacherId}")
                .contains("t.status IN (2, 3)")
                .contains("pending_approval_count")
                .contains("guided_team_count");
    }
}

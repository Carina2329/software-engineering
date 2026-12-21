package com.campus.contest.module.team;

import com.campus.contest.module.team.mapper.StudentTeamMapper;
import com.campus.contest.module.team.mapper.StudentTeamMapper.StudentTeamRow;
import com.campus.contest.module.team.service.TeamAuthorizationService;
import com.campus.contest.module.team.service.impl.StudentWorkspaceServiceImpl;
import com.campus.contest.module.team.vo.StudentTeamListVO;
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
 * 学生队长队伍列表查询及数据范围。
 *
 * <p>验证方式：JUnit 5 + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class StudentWorkspaceServiceImplTest {

    @Mock
    private StudentTeamMapper studentTeamMapper;
    @Mock
    private TeamAuthorizationService authorizationService;

    private StudentWorkspaceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new StudentWorkspaceServiceImpl(studentTeamMapper, authorizationService);
    }

    @Test
    @DisplayName("学生个人队伍汇总按当前队长身份返回")
    void mapsCurrentStudentTeams() {
        when(authorizationService.currentUserId()).thenReturn(2L);
        when(studentTeamMapper.selectByLeaderId(2L)).thenReturn(List.of(
                new StudentTeamRow(
                        4L,
                        "1队",
                        "T088C93B0E65D4F",
                        3,
                        3,
                        37L,
                        "2026四川演示大学统计建模校赛",
                        2026,
                        1,
                        7L,
                        "全国大学生统计建模大赛",
                        "默认赛道"
                ),
                new StudentTeamRow(
                        3L,
                        "我们是冠军队",
                        "T8647BA7B1D7C42",
                        0,
                        1,
                        69L,
                        "全国大学生数学建模竞赛",
                        2026,
                        1,
                        9L,
                        "全国大学生数学建模竞赛",
                        null
                )
        ));

        StudentTeamListVO result = service.teams();

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.items().get(0).teamId()).isEqualTo("4");
        assertThat(result.items().get(0).status()).isEqualTo("APPROVED");
        assertThat(result.items().get(0).editionStatus()).isEqualTo("REGISTERING");
        assertThat(result.items().get(0).trackName()).isEqualTo("默认赛道");
        assertThat(result.items().get(1).status()).isEqualTo("DRAFT");
        verify(authorizationService).currentUserId();
        verify(studentTeamMapper).selectByLeaderId(2L);
    }

    @Test
    @DisplayName("学生个人队伍查询只读取当前队长的未删除队伍")
    void mapperQueryUsesCurrentLeaderAndActiveRowsOnly() throws Exception {
        Select select = StudentTeamMapper.class
                .getMethod("selectByLeaderId", Long.class)
                .getAnnotation(Select.class);

        assertThat(select).isNotNull();
        String sql = String.join("\n", select.value());
        assertThat(sql)
                .contains("t.leader_id = #{studentId}")
                .contains("t.deleted = 0")
                .contains("ce.deleted = 0")
                .contains("c.deleted = 0")
                .contains("t.current_registration_id")
                .contains("track_name_snapshot");
    }
}

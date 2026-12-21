package com.campus.contest.module.team;

import com.campus.contest.module.team.controller.StudentWorkspaceController;
import com.campus.contest.module.team.service.StudentWorkspaceService;
import com.campus.contest.module.team.vo.StudentTeamItemVO;
import com.campus.contest.module.team.vo.StudentTeamListVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 学生工作台接口授权和响应。
 *
 * <p>验证方式：JUnit 5 + Spring MockMvc + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class StudentWorkspaceControllerTest {

    @Mock
    private StudentWorkspaceService studentWorkspaceService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new StudentWorkspaceController(studentWorkspaceService))
                .build();
    }

    @Test
    void exposesCurrentStudentTeams() throws Exception {
        when(studentWorkspaceService.teams()).thenReturn(
                new StudentTeamListVO(
                        List.of(new StudentTeamItemVO(
                                "4",
                                "1队",
                                "T088C93B0E65D4F",
                                "APPROVED",
                                3,
                                "37",
                                "2026四川演示大学统计建模校赛",
                                2026,
                                "REGISTERING",
                                "7",
                                "全国大学生统计建模大赛",
                                "默认赛道"
                        )),
                        1
                )
        );

        mockMvc.perform(get("/api/v1/students/me/teams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].team_id").value("4"))
                .andExpect(jsonPath("$.data.items[0].edition_id").value("37"));

        verify(studentWorkspaceService).teams();
    }

    @Test
    void requiresTeamListPermission() throws Exception {
        PreAuthorize annotation = StudentWorkspaceController.class
                .getMethod("teams")
                .getAnnotation(PreAuthorize.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).contains("team:list");
    }
}

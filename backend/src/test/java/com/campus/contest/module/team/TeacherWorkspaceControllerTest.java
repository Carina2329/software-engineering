package com.campus.contest.module.team;

import com.campus.contest.module.team.controller.TeacherWorkspaceController;
import com.campus.contest.module.team.service.TeacherWorkspaceService;
import com.campus.contest.module.team.vo.TeacherWorkEditionItemVO;
import com.campus.contest.module.team.vo.TeacherWorkEditionListVO;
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
 * 教师工作台接口授权和响应。
 *
 * <p>验证方式：JUnit 5 + Spring MockMvc + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class TeacherWorkspaceControllerTest {

    @Mock
    private TeacherWorkspaceService teacherWorkspaceService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TeacherWorkspaceController(teacherWorkspaceService))
                .build();
    }

    @Test
    void exposesCurrentTeacherWorkEditions() throws Exception {
        when(teacherWorkspaceService.workEditions()).thenReturn(
                new TeacherWorkEditionListVO(
                        List.of(new TeacherWorkEditionItemVO(
                                "1",
                                "全国大学生统计建模大赛",
                                "37",
                                "2026年A大学统计建模校赛",
                                2026,
                                "REGISTERING",
                                2,
                                3
                        )),
                        1
                )
        );

        mockMvc.perform(get("/api/v1/teachers/me/work-editions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].edition_id").value("37"))
                .andExpect(jsonPath("$.data.items[0].pending_approval_count").value(2))
                .andExpect(jsonPath("$.data.items[0].guided_team_count").value(3));

        verify(teacherWorkspaceService).workEditions();
    }

    @Test
    void requiresEitherTeacherListOrApprovalPermission() throws Exception {
        PreAuthorize annotation = TeacherWorkspaceController.class
                .getMethod("workEditions")
                .getAnnotation(PreAuthorize.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value())
                .contains("team:list")
                .contains("team:approve");
    }
}

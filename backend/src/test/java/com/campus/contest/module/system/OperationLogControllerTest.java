package com.campus.contest.module.system;

import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.module.system.controller.OperationLogController;
import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.service.OperationLogQueryService;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogItemVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperationLogControllerTest {

    private OperationLogQueryService queryService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        queryService = mock(OperationLogQueryService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new OperationLogController(queryService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void bindsSnakeCaseQueryParametersAndSerializesFixedListItemFields() throws Exception {
        OperationLogItemVO item = new OperationLogItemVO(
                "9",
                "5",
                "FILE",
                "UPLOAD_INIT",
                "SUCCESS",
                "/api/v1/uploads",
                "trace-1",
                12,
                OffsetDateTime.parse("2026-12-16T14:30:00+08:00")
        );
        when(queryService.page(any())).thenReturn(new OperationLogPageVO(
                List.of(item),
                1,
                2,
                50,
                false
        ));

        mockMvc.perform(get("/api/v1/operation-logs")
                        .param("page", "2")
                        .param("size", "50")
                        .param("sort", "-created_at")
                        .param("user_id", "5")
                        .param("module", "FILE")
                        .param("operation", "UPLOAD_INIT")
                        .param("result", "SUCCESS")
                        .param("trace_id", "trace-1")
                        .param("created_from", "2026-12-16T06:30:00Z")
                        .param("created_to", "2026-12-16T07:30:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.has_more").value(false))
                .andExpect(jsonPath("$.data.items[0].user_id").value("5"))
                .andExpect(jsonPath("$.data.items[0].request_uri").value("/api/v1/uploads"))
                .andExpect(jsonPath("$.data.items[0].trace_id").value("trace-1"))
                .andExpect(jsonPath("$.data.items[0].duration_ms").value(12));

        ArgumentCaptor<OperationLogPageQuery> captor =
                ArgumentCaptor.forClass(OperationLogPageQuery.class);
        verify(queryService).page(captor.capture());
        OperationLogPageQuery query = captor.getValue();
        assertThat(query.getPage()).isEqualTo(2);
        assertThat(query.getSize()).isEqualTo(50);
        assertThat(query.getSort()).isEqualTo("-created_at");
        assertThat(query.getUserId()).isEqualTo(5L);
        assertThat(query.getModule()).isEqualTo("FILE");
        assertThat(query.getOperation()).isEqualTo("UPLOAD_INIT");
        assertThat(query.getResult()).isEqualTo("SUCCESS");
        assertThat(query.getTraceId()).isEqualTo("trace-1");
        assertThat(query.getCreatedFrom()).isEqualTo(OffsetDateTime.parse("2026-12-16T06:30:00Z"));
        assertThat(query.getCreatedTo()).isEqualTo(OffsetDateTime.parse("2026-12-16T07:30:00Z"));
    }

    @Test
    void detailReturnsFixedTwelveFieldPayload() throws Exception {
        OperationLogDetailVO detail = new OperationLogDetailVO(
                "9",
                "5",
                "FILE",
                "UPLOAD_INIT",
                "SUCCESS",
                "/api/v1/uploads",
                "POST",
                "127.0.0.1",
                12,
                "trace-1",
                "{\"truncated\":true,\"preview\":\"safe\"}",
                OffsetDateTime.parse("2026-12-16T14:30:00+08:00")
        );
        when(queryService.detail(9L)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/operation-logs/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("9"))
                .andExpect(jsonPath("$.data.request_method").value("POST"))
                .andExpect(jsonPath("$.data.trace_id").value("trace-1"))
                .andExpect(jsonPath("$.data.params").value("{\"truncated\":true,\"preview\":\"safe\"}"));
        verify(queryService).detail(9L);
    }

    @Test
    void invalidQueryParameterBindingReturnsInvalidParam() throws Exception {
        mockMvc.perform(get("/api/v1/operation-logs").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
        mockMvc.perform(get("/api/v1/operation-logs").param("created_from", "not-a-time"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    void bothEndpointsRequireOperationLogPermission() throws Exception {
        assertPreAuthorize("list");
        assertPreAuthorize("detail");
    }

    private void assertPreAuthorize(String methodName) throws Exception {
        Method method = Arrays.stream(OperationLogController.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
        PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasAuthority('system:log:list')");
    }
}

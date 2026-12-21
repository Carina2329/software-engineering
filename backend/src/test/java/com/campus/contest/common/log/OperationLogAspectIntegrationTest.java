package com.campus.contest.common.log;

import com.campus.contest.common.Result;
import com.campus.contest.common.trace.TraceContext;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AuditLogService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        classes = OperationLogAspectIntegrationTest.TestApplication.class,
        properties = "logging.file.path=target/operation-log-it"
)
@AutoConfigureMockMvc(addFilters = false)
class OperationLogAspectIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private ObjectMapper objectMapper;

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @Test
    void springAopProxyWritesOperationFileAndDatabaseAudit() throws Exception {
        TraceContext.startTrace("trace_aop_it_1234567890");

        String responseBody = mockMvc.perform(post("/api/v1/test-operation-log")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"secret-value\",\"name\":\"visible\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        JsonNode response = objectMapper.readTree(responseBody);
        assertThat(response.path("code").asInt()).isZero();
        assertThat(response.path("data").path("upload_id").asText()).isEqualTo("99");

        ArgumentCaptor<AuditLogCommand> captor = ArgumentCaptor.forClass(AuditLogCommand.class);
        verify(auditLogService).record(captor.capture());
        AuditLogCommand command = captor.getValue();
        assertThat(command.module()).isEqualTo("TEST");
        assertThat(command.operation()).isEqualTo("AOP_DEMO");
        assertThat(command.result()).isZero();
        assertThat(command.traceId()).isEqualTo("trace_aop_it_1234567890");
        assertThat(command.params())
                .contains("\"upload_id\":\"99\"", "\"password\":\"[REDACTED]\"")
                .doesNotContain("secret-value");

        Path operationLog = Path.of("target", "operation-log-it", "operation.log");
        assertThat(operationLog).exists();
        String content = Files.readString(operationLog, StandardCharsets.UTF_8);
        assertThat(content)
                .contains(
                        "traceId=trace_aop_it_1234567890",
                        "event=OPERATION",
                        "module=TEST",
                        "operation=AOP_DEMO",
                        "result=SUCCESS"
                )
                .doesNotContain("secret-value");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration"
    })
    @Import({
            OperationLogAspect.class,
            OperationLogRecorder.class,
            LogSanitizer.class,
            TestApplication.DemoController.class
    })
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @RestController
        static class DemoController {

            @PostMapping("/api/v1/test-operation-log")
            @OperationLog(module = "TEST", operation = "AOP_DEMO", persistDb = true)
            Result<Map<String, Object>> execute(@RequestBody Map<String, Object> body) {
                return Result.ok(Map.of("upload_id", "99"));
            }
        }
    }
}

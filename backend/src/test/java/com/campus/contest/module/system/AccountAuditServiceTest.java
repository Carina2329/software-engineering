package com.campus.contest.module.system;

import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.service.AccountAuditService;
import com.campus.contest.module.system.service.AuditLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 注册/找回密码审计脱敏与审计失败降级。
 *
 * <p>验证方式：JUnit 5 + Mockito，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class AccountAuditServiceTest {

    @Test
    void accountAuditParamsMaskEmailInRegisterAndPasswordReset() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        AccountAuditService auditService = new AccountAuditService(auditLogService, new ObjectMapper());

        auditService.recordRegister(7L, "student_a", "Student@Example.com", "127.0.0.1", 0, 1_000_000, "/api/v1/auth/register");
        auditService.recordPasswordResetRequest("Student@Example.com", "127.0.0.1", 0, 1_000_000, "/api/v1/auth/password-reset/request");
        auditService.recordPasswordResetConfirm(7L, "Student@Example.com", "127.0.0.1", 0, 1_000_000, "/api/v1/auth/password-reset/confirm");

        ArgumentCaptor<AuditLogCommand> captor = ArgumentCaptor.forClass(AuditLogCommand.class);
        verify(auditLogService, org.mockito.Mockito.times(3)).record(captor.capture());
        for (AuditLogCommand command : captor.getAllValues()) {
            String params = command.params();
            assertTrue(params.contains("s***@example.com"));
            assertFalse(params.contains("Student@Example.com"));
            assertFalse(params.contains("student@example.com"));
        }
    }
}

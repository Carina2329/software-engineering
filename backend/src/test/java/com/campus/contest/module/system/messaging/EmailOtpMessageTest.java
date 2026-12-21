package com.campus.contest.module.system.messaging;

import com.campus.contest.module.system.enums.EmailOtpScene;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OTP 消息序列化和字段校验。
 *
 * <p>验证方式：JUnit 5，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class EmailOtpMessageTest {

    @Test
    void toStringDoesNotExposeEmailOrOtp() {
        EmailOtpMessage message = new EmailOtpMessage(
                "challenge-1",
                "student@example.edu",
                EmailOtpScene.LOGIN,
                "123456",
                Instant.parse("2026-11-13T10:00:00Z"),
                "trace-1",
                false,
                2,
                1
        );

        String text = message.toString();
        assertFalse(text.contains("student@example.edu"));
        assertFalse(text.contains("123456"));
        assertTrue(text.contains("challenge-1"));
        assertTrue(text.contains("retryCount=2"));
        assertTrue(text.contains("busyCheckCount=1"));
    }
}

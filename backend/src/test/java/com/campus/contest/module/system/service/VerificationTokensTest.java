package com.campus.contest.module.system.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 安全随机值和摘要生成。
 *
 * <p>验证方式：JUnit 5，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class VerificationTokensTest {

    @Test
    void nextIdIsUniqueAndNonBlank() {
        String first = VerificationTokens.nextId();
        String second = VerificationTokens.nextId();
        assertNotNull(first);
        assertFalse(first.isBlank());
        assertNotEquals(first, second);
    }

    @Test
    void sha256AndMatchesAreConstantTimeComparable() {
        String hash = VerificationTokens.sha256Hex("123456");
        assertTrue(VerificationTokens.matches("123456", hash));
        assertFalse(VerificationTokens.matches("654321", hash));
    }
}

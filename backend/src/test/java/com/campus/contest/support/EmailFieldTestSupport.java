package com.campus.contest.support;

import com.campus.contest.module.system.crypto.EmailFieldCryptoService;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * 测试夹具使用的邮箱字段加密工具；密钥每次测试 JVM 随机生成，不提交真实密钥。
 */
public final class EmailFieldTestSupport {

    private static final String ENCRYPT_KEY = randomKey();
    private static final String INDEX_KEY = randomKey();
    private static final EmailFieldCryptoService CRYPTO =
            EmailFieldCryptoService.forKeys(ENCRYPT_KEY, INDEX_KEY);

    private EmailFieldTestSupport() {
    }

    public static EmailFieldCryptoService crypto() {
        return CRYPTO;
    }

    public static String encryptedEmail(String plaintext) {
        return CRYPTO.encrypt(plaintext);
    }

    public static String emailHash(String plaintext) {
        return CRYPTO.blindIndex(plaintext);
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}

package com.campus.contest.common.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 字段级 AES-256-GCM 加解密服务。
 *
 * <p>演示方案：前端构建期密钥可被提取，只避免请求体明文直接展示，不抗恶意客户端，
 * 真正传输安全仍依赖 HTTPS。</p>
 */
@Component
public class PayloadCryptoService {

    public static final String ENV_NAME = "PAYLOAD_CRYPTO_KEY";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    @Autowired
    public PayloadCryptoService(ConfigurableEnvironment environment) {
        this(requireEnvironmentKey(environment));
    }

    private PayloadCryptoService(String encodedKey) {
        byte[] keyBytes = decodeKey(encodedKey);
        this.key = new SecretKeySpec(keyBytes, "AES");
        Arrays.fill(keyBytes, (byte) 0);
    }

    public static PayloadCryptoService forKey(String encodedKey) {
        return new PayloadCryptoService(encodedKey);
    }

    public EncryptedPayload encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("待加密内容不能为空");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedPayload(
                    Base64.getEncoder().encodeToString(iv),
                    Base64.getEncoder().encodeToString(ciphertext)
            );
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("AES-GCM 加密失败", exception);
        }
    }

    public String decrypt(EncryptedPayload payload) {
        if (payload == null) {
            throw new PayloadCryptoException("密文格式错误");
        }
        return decrypt(payload.iv(), payload.ciphertext());
    }

    public String decrypt(String ivBase64, String ciphertextBase64) {
        if (ivBase64 == null || ciphertextBase64 == null) {
            throw new PayloadCryptoException("密文格式错误");
        }

        byte[] iv;
        byte[] ciphertext;
        try {
            iv = Base64.getDecoder().decode(ivBase64);
            ciphertext = Base64.getDecoder().decode(ciphertextBase64);
        } catch (IllegalArgumentException exception) {
            throw new PayloadCryptoException("密文格式错误");
        }
        if (iv.length != IV_BYTES || ciphertext.length < TAG_BYTES) {
            throw new PayloadCryptoException("密文格式错误");
        }

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw new PayloadCryptoException("密文校验失败");
        }
    }

    private static String requireEnvironmentKey(ConfigurableEnvironment environment) {
        PropertySource<?> source = environment.getPropertySources()
                .get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        Object value = source == null ? null : source.getProperty(ENV_NAME);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException(
                    ENV_NAME + " 未配置；必须通过环境变量提供 Base64 编码的 32 字节密钥"
            );
        }
        return value.toString();
    }

    private static byte[] decodeKey(String encodedKey) {
        if (encodedKey == null || encodedKey.isBlank()) {
            throw new IllegalStateException(
                    ENV_NAME + " 未配置；必须通过环境变量提供 Base64 编码的 32 字节密钥"
            );
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(ENV_NAME + " 必须是合法的 Base64 字符串");
        }
        if (decoded.length != KEY_BYTES) {
            Arrays.fill(decoded, (byte) 0);
            throw new IllegalStateException(ENV_NAME + " 解码后必须为 32 字节");
        }
        return decoded;
    }
}

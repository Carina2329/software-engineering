package com.campus.contest.module.system.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * sys_user.email 字段级加解密服务。
 *
 * <p>只从环境变量读取两把独立密钥：</p>
 * <ul>
 *   <li>DB_FIELD_EMAIL_ENCRYPT_KEY：AES-256-GCM 密钥，Base64 解码后必须为 32 字节；</li>
 *   <li>DB_FIELD_EMAIL_INDEX_KEY：HMAC-SHA256 盲索引密钥，Base64 解码后必须为 32 字节。</li>
 * </ul>
 */
@Component
public class EmailFieldCryptoService {

    public static final String ENCRYPT_KEY_ENV = "DB_FIELD_EMAIL_ENCRYPT_KEY";
    public static final String INDEX_KEY_ENV = "DB_FIELD_EMAIL_INDEX_KEY";

    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String VERSION_PREFIX = "v1:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec encryptionKey;
    private final SecretKeySpec indexKey;

    @Autowired
    public EmailFieldCryptoService(ConfigurableEnvironment environment) {
        this(
                requireEnvironmentKey(environment, ENCRYPT_KEY_ENV),
                requireEnvironmentKey(environment, INDEX_KEY_ENV)
        );
    }

    private EmailFieldCryptoService(String encryptedKeyBase64, String indexKeyBase64) {
        byte[] encryptedKeyBytes = decodeKey(encryptedKeyBase64, ENCRYPT_KEY_ENV);
        SecretKeySpec encryption;
        SecretKeySpec index;
        try {
            byte[] indexKeyBytes = decodeKey(indexKeyBase64, INDEX_KEY_ENV);
            try {
                encryption = new SecretKeySpec(encryptedKeyBytes, "AES");
                index = new SecretKeySpec(indexKeyBytes, HMAC_ALGORITHM);
            } finally {
                Arrays.fill(indexKeyBytes, (byte) 0);
            }
        } finally {
            Arrays.fill(encryptedKeyBytes, (byte) 0);
        }
        this.encryptionKey = encryption;
        this.indexKey = index;
    }

    public static EmailFieldCryptoService forKeys(
            String encryptedKeyBase64,
            String indexKeyBase64
    ) {
        return new EmailFieldCryptoService(encryptedKeyBase64, indexKeyBase64);
    }

    public static EmailFieldCryptoService fromEnvironment() {
        return fromEnvironment(System.getenv());
    }

    static EmailFieldCryptoService fromEnvironment(Map<String, String> environment) {
        return new EmailFieldCryptoService(
                environment.get(ENCRYPT_KEY_ENV),
                environment.get(INDEX_KEY_ENV)
        );
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            throw new EmailFieldCryptoException("邮箱明文不能为空");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return VERSION_PREFIX
                    + Base64.getEncoder().encodeToString(iv)
                    + ":"
                    + Base64.getEncoder().encodeToString(ciphertext);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("邮箱字段加密失败", exception);
        }
    }

    public String decrypt(String ciphertext) {
        if (ciphertext == null || !ciphertext.startsWith(VERSION_PREFIX)) {
            throw new EmailFieldCryptoException("邮箱密文格式错误");
        }
        String[] parts = ciphertext.split(":", 3);
        if (parts.length != 3) {
            throw new EmailFieldCryptoException("邮箱密文格式错误");
        }

        byte[] iv;
        byte[] encrypted;
        try {
            iv = Base64.getDecoder().decode(parts[1]);
            encrypted = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException exception) {
            throw new EmailFieldCryptoException("邮箱密文格式错误");
        }
        if (iv.length != IV_BYTES || encrypted.length < TAG_BYTES) {
            throw new EmailFieldCryptoException("邮箱密文格式错误");
        }

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw new EmailFieldCryptoException("邮箱密文校验失败");
        }
    }

    public String blindIndex(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null || normalized.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(indexKey);
            byte[] digest = mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("邮箱盲索引计算失败", exception);
        }
    }

    public boolean isEncryptedValue(String value) {
        return value != null && value.startsWith(VERSION_PREFIX);
    }

    public String normalizeEmail(String email) {
        if (email == null) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String requireEnvironmentKey(
            ConfigurableEnvironment environment,
            String name
    ) {
        PropertySource<?> source = environment.getPropertySources()
                .get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        Object value = source == null ? null : source.getProperty(name);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException(name + " 未配置；必须通过环境变量提供 Base64 编码的 32 字节密钥");
        }
        return value.toString();
    }

    private static byte[] decodeKey(String encodedKey, String name) {
        if (encodedKey == null || encodedKey.isBlank()) {
            throw new IllegalStateException(name + " 未配置；必须通过环境变量提供 Base64 编码的 32 字节密钥");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(name + " 必须是合法的 Base64 字符串");
        }
        if (decoded.length != KEY_BYTES) {
            Arrays.fill(decoded, (byte) 0);
            throw new IllegalStateException(name + " 解码后必须为 32 字节");
        }
        return decoded;
    }
}

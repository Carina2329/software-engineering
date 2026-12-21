package com.campus.contest.common.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * AES-256-GCM 请求字段加解密、密钥校验和异常边界。
 *
 * <p>验证方式：JUnit 5 + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class PayloadCryptoServiceTest {

    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int GCM_TAG_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void encryptsAndDecryptsWithAes256Gcm() {
        PayloadCryptoService service = PayloadCryptoService.forKey(randomKey());
        String plaintext = "2026" + randomSuffix();

        EncryptedPayload payload = service.encrypt(plaintext);

        assertThat(Base64.getDecoder().decode(payload.iv())).hasSize(IV_BYTES);
        assertThat(Base64.getDecoder().decode(payload.ciphertext()))
                .hasSizeGreaterThanOrEqualTo(GCM_TAG_BYTES);
        assertThat(service.decrypt(payload)).isEqualTo(plaintext);
    }

    @Test
    void usesRandomIvForEveryEncryption() {
        PayloadCryptoService service = PayloadCryptoService.forKey(randomKey());
        String plaintext = "20260001";

        EncryptedPayload first = service.encrypt(plaintext);
        EncryptedPayload second = service.encrypt(plaintext);

        assertThat(first.iv()).isNotEqualTo(second.iv());
        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
    }

    @Test
    void rejectsTamperedCiphertext() {
        PayloadCryptoService service = PayloadCryptoService.forKey(randomKey());
        EncryptedPayload payload = service.encrypt("20260001");
        byte[] ciphertext = Base64.getDecoder().decode(payload.ciphertext());
        ciphertext[ciphertext.length - 1] ^= 0x01;
        EncryptedPayload tampered = new EncryptedPayload(
                payload.iv(),
                Base64.getEncoder().encodeToString(ciphertext)
        );

        assertThatThrownBy(() -> service.decrypt(tampered))
                .isInstanceOf(PayloadCryptoException.class)
                .hasMessage("密文校验失败");
    }

    @Test
    void rejectsWrongKey() {
        PayloadCryptoService encryptor = PayloadCryptoService.forKey(randomKey());
        PayloadCryptoService decryptor = PayloadCryptoService.forKey(randomKey());
        EncryptedPayload payload = encryptor.encrypt("20260001");

        assertThatThrownBy(() -> decryptor.decrypt(payload))
                .isInstanceOf(PayloadCryptoException.class)
                .hasMessage("密文校验失败");
    }

    @Test
    void rejectsMalformedCiphertextFormat() {
        PayloadCryptoService service = PayloadCryptoService.forKey(randomKey());
        String badIv = Base64.getEncoder().encodeToString(new byte[IV_BYTES - 1]);
        String validCiphertext = Base64.getEncoder().encodeToString(new byte[32]);

        assertThatThrownBy(() -> service.decrypt("not-base64", validCiphertext))
                .isInstanceOf(PayloadCryptoException.class)
                .hasMessage("密文格式错误");
        assertThatThrownBy(() -> service.decrypt(badIv, validCiphertext))
                .isInstanceOf(PayloadCryptoException.class)
                .hasMessage("密文格式错误");
    }

    @Test
    void startsWithValidEnvironmentKey() {
        String key = randomKey();

        try (ConfigurableApplicationContext context = startContext(key, true)) {
            PayloadCryptoService service = context.getBean(PayloadCryptoService.class);
            EncryptedPayload payload = service.encrypt("20260001");
            assertThat(service.decrypt(payload)).isEqualTo("20260001");
        }
    }

    @Test
    void missingEnvironmentKeyFailsStartup() {
        BeanCreationException exception = assertThrows(BeanCreationException.class, () -> {
            try (ConfigurableApplicationContext ignored = startContext(null, true)) {
                // 缺少 PAYLOAD_CRYPTO_KEY 时不应启动成功
            }
        });

        assertThat(messagesOf(exception)).contains(PayloadCryptoService.ENV_NAME);
    }

    @Test
    void invalidEnvironmentKeyFailsStartup() {
        List<String> invalidKeys = List.of(
                "not-base64!",
                Base64.getEncoder().encodeToString(new byte[KEY_BYTES - 1]),
                Base64.getEncoder().encodeToString(new byte[KEY_BYTES + 1])
        );

        for (String invalidKey : invalidKeys) {
            BeanCreationException exception = assertThrows(BeanCreationException.class, () -> {
                try (ConfigurableApplicationContext ignored = startContext(invalidKey, true)) {
                    // 非法 PAYLOAD_CRYPTO_KEY 时不应启动成功
                }
            });

            assertThat(messagesOf(exception)).contains(PayloadCryptoService.ENV_NAME);
            assertThat(messagesOf(exception)).doesNotContain(invalidKey);
        }
    }

    @Test
    void doesNotReadKeyFromNonEnvironmentPropertySource() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().addFirst(new MapPropertySource(
                "test-config",
                Map.of(PayloadCryptoService.ENV_NAME, randomKey())
        ));

        assertThatThrownBy(() -> new PayloadCryptoService(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PayloadCryptoService.ENV_NAME);
    }

    private static ConfigurableApplicationContext startContext(
            String key,
            boolean exposeSystemEnvironment
    ) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        ConfigurableEnvironment environment = context.getEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        if (exposeSystemEnvironment) {
            Map<String, Object> variables = new HashMap<>();
            if (key != null) {
                variables.put(PayloadCryptoService.ENV_NAME, key);
            }
            environment.getPropertySources().addFirst(new MapPropertySource(
                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    variables
            ));
        }
        context.register(PayloadCryptoService.class);
        context.refresh();
        return context;
    }

    private static String messagesOf(Throwable throwable) {
        StringBuilder messages = new StringBuilder();
        Throwable current = throwable;
        while (current != null) {
            if (current.getMessage() != null) {
                messages.append(current.getMessage()).append('\n');
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return messages.toString();
    }

    private static String randomKey() {
        byte[] key = new byte[KEY_BYTES];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private static String randomSuffix() {
        byte[] suffix = new byte[6];
        RANDOM.nextBytes(suffix);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(suffix);
    }
}

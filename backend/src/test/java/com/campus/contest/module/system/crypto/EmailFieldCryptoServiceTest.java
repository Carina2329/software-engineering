package com.campus.contest.module.system.crypto;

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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 数据库邮箱 AES-GCM 加密与 HMAC 盲索引。
 *
 * <p>验证方式：JUnit 5 + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class EmailFieldCryptoServiceTest {

    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int GCM_TAG_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void encryptUsesVersionedAesGcmFormatAndRoundTrips() {
        EmailFieldCryptoService service = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        String plaintext = "Student@Example.com";

        String encrypted = service.encrypt(plaintext);

        assertThat(encrypted).startsWith("v1:");
        String[] parts = encrypted.split(":", 3);
        assertThat(parts).hasSize(3);
        assertThat(Base64.getDecoder().decode(parts[1])).hasSize(IV_BYTES);
        assertThat(Base64.getDecoder().decode(parts[2]))
                .hasSizeGreaterThanOrEqualTo(GCM_TAG_BYTES);
        assertThat(service.decrypt(encrypted)).isEqualTo(plaintext);
    }

    @Test
    void encryptionUsesRandomIv() {
        EmailFieldCryptoService service = EmailFieldCryptoService.forKeys(randomKey(), randomKey());

        String first = service.encrypt("student@example.edu");
        String second = service.encrypt("student@example.edu");

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void rejectsTamperedCiphertext() {
        EmailFieldCryptoService service = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        String[] parts = service.encrypt("student@example.edu").split(":", 3);
        byte[] ciphertext = Base64.getDecoder().decode(parts[2]);
        ciphertext[ciphertext.length - 1] ^= 0x01;
        String tampered = "v1:" + parts[1] + ":" + Base64.getEncoder().encodeToString(ciphertext);

        assertThatThrownBy(() -> service.decrypt(tampered))
                .isInstanceOf(EmailFieldCryptoException.class);
    }

    @Test
    void rejectsWrongEncryptionKey() {
        EmailFieldCryptoService encryptor = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        EmailFieldCryptoService decryptor = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        String encrypted = encryptor.encrypt("student@example.edu");

        assertThatThrownBy(() -> decryptor.decrypt(encrypted))
                .isInstanceOf(EmailFieldCryptoException.class);
    }

    @Test
    void rejectsMalformedCiphertext() {
        EmailFieldCryptoService service = EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        String validHash = service.encrypt("student@example.edu");
        String[] parts = validHash.split(":", 3);
        String shortIv = Base64.getEncoder().encodeToString(new byte[IV_BYTES - 1]);
        String shortCiphertext = Base64.getEncoder().encodeToString(new byte[GCM_TAG_BYTES - 1]);

        assertThatThrownBy(() -> service.decrypt("student@example.edu"))
                .isInstanceOf(EmailFieldCryptoException.class);
        assertThatThrownBy(() -> service.decrypt("v1:" + parts[1]))
                .isInstanceOf(EmailFieldCryptoException.class);
        assertThatThrownBy(() -> service.decrypt("v1:not-base64:" + parts[2]))
                .isInstanceOf(EmailFieldCryptoException.class);
        assertThatThrownBy(() -> service.decrypt("v1:" + shortIv + ":" + parts[2]))
                .isInstanceOf(EmailFieldCryptoException.class);
        assertThatThrownBy(() -> service.decrypt("v1:" + parts[1] + ":" + shortCiphertext))
                .isInstanceOf(EmailFieldCryptoException.class);
    }

    @Test
    void blindIndexIsStableAndNormalizesEmail() {
        EmailFieldCryptoService service = EmailFieldCryptoService.forKeys(randomKey(), randomKey());

        String hash = service.blindIndex(" Student@Example.COM ");

        assertThat(hash).matches("[0-9a-f]{64}");
        assertThat(hash).isEqualTo(service.blindIndex("student@example.com"));
        assertThat(hash).isNotEqualTo(service.blindIndex("other@example.com"));
        EmailFieldCryptoService otherIndexKey =
                EmailFieldCryptoService.forKeys(randomKey(), randomKey());
        assertThat(otherIndexKey.blindIndex("student@example.com")).isNotEqualTo(hash);
    }

    @Test
    void missingOrInvalidEnvironmentKeysFailFast() {
        String valid = randomKey();

        assertThatThrownBy(() -> EmailFieldCryptoService.fromEnvironment(Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EmailFieldCryptoService.ENCRYPT_KEY_ENV);

        Map<String, String> invalidEncrypt = new HashMap<>();
        invalidEncrypt.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, "not-base64");
        invalidEncrypt.put(EmailFieldCryptoService.INDEX_KEY_ENV, valid);
        assertThatThrownBy(() -> EmailFieldCryptoService.fromEnvironment(invalidEncrypt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EmailFieldCryptoService.ENCRYPT_KEY_ENV)
                .hasMessageNotContaining("not-base64");

        Map<String, String> shortEncrypt = new HashMap<>();
        String shortKey = Base64.getEncoder().encodeToString(new byte[KEY_BYTES - 1]);
        shortEncrypt.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, shortKey);
        shortEncrypt.put(EmailFieldCryptoService.INDEX_KEY_ENV, valid);
        assertThatThrownBy(() -> EmailFieldCryptoService.fromEnvironment(shortEncrypt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EmailFieldCryptoService.ENCRYPT_KEY_ENV)
                .hasMessageNotContaining(shortKey);

        Map<String, String> missingIndex = new HashMap<>();
        missingIndex.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, valid);
        assertThatThrownBy(() -> EmailFieldCryptoService.fromEnvironment(missingIndex))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EmailFieldCryptoService.INDEX_KEY_ENV);

        Map<String, String> invalidIndex = new HashMap<>();
        String invalidIndexKey = Base64.getEncoder().encodeToString(new byte[KEY_BYTES + 1]);
        invalidIndex.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, valid);
        invalidIndex.put(EmailFieldCryptoService.INDEX_KEY_ENV, invalidIndexKey);
        assertThatThrownBy(() -> EmailFieldCryptoService.fromEnvironment(invalidIndex))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EmailFieldCryptoService.INDEX_KEY_ENV)
                .hasMessageNotContaining(invalidIndexKey);
    }

    @Test
    void springConstructionReadsOnlySystemEnvironment() {
        String validEncryptKey = randomKey();
        String validIndexKey = randomKey();
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().addFirst(new MapPropertySource(
                "test-config",
                Map.of(
                        EmailFieldCryptoService.ENCRYPT_KEY_ENV, validEncryptKey,
                        EmailFieldCryptoService.INDEX_KEY_ENV, validIndexKey
                )
        ));

        assertThrows(IllegalStateException.class, () -> new EmailFieldCryptoService(environment));

        environment.getPropertySources().addFirst(new MapPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of(
                        EmailFieldCryptoService.ENCRYPT_KEY_ENV, validEncryptKey,
                        EmailFieldCryptoService.INDEX_KEY_ENV, validIndexKey
                )
        ));
        EmailFieldCryptoService service = new EmailFieldCryptoService(environment);
        assertThat(service.decrypt(service.encrypt("student@example.edu")))
                .isEqualTo("student@example.edu");
    }

    @Test
    void startsSpringContextWithValidEnvironmentKeys() {
        String encryptKey = randomKey();
        String indexKey = randomKey();

        try (ConfigurableApplicationContext context = startContext(encryptKey, indexKey)) {
            EmailFieldCryptoService service = context.getBean(EmailFieldCryptoService.class);
            String encrypted = service.encrypt("student@example.edu");
            assertThat(service.decrypt(encrypted)).isEqualTo("student@example.edu");
            assertThat(service.blindIndex("student@example.edu")).hasSize(64);
        }
    }

    @Test
    void missingEnvironmentKeysFailSpringStartup() {
        BeanCreationException exception = assertThrows(BeanCreationException.class, () -> {
            try (ConfigurableApplicationContext ignored = startContext(randomKey(), null)) {
                // 缺少 DB_FIELD_EMAIL_INDEX_KEY 时不应启动成功。
            }
        });

        assertThat(messagesOf(exception)).contains(EmailFieldCryptoService.INDEX_KEY_ENV);
    }

    @Test
    void invalidEnvironmentKeyFailsSpringStartupWithoutLeakingValue() {
        String invalidKey = Base64.getEncoder().encodeToString(new byte[KEY_BYTES - 1]);
        BeanCreationException exception = assertThrows(BeanCreationException.class, () -> {
            try (ConfigurableApplicationContext ignored = startContext(invalidKey, randomKey())) {
                // 非法密钥长度不应启动成功。
            }
        });

        assertThat(messagesOf(exception))
                .contains(EmailFieldCryptoService.ENCRYPT_KEY_ENV)
                .doesNotContain(invalidKey);
    }

    private static ConfigurableApplicationContext startContext(
            String encryptKey,
            String indexKey
    ) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        ConfigurableEnvironment environment = context.getEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        Map<String, Object> variables = new HashMap<>();
        if (encryptKey != null) {
            variables.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, encryptKey);
        }
        if (indexKey != null) {
            variables.put(EmailFieldCryptoService.INDEX_KEY_ENV, indexKey);
        }
        environment.getPropertySources().addFirst(new MapPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                variables
        ));
        context.register(EmailFieldCryptoService.class);
        context.refresh();
        return context;
    }

    private static String messagesOf(Throwable throwable) {
        StringBuilder messages = new StringBuilder();
        Throwable current = throwable;
        while (current != null) {
            messages.append(current.getMessage()).append('\n');
            current = current.getCause();
        }
        return messages.toString();
    }

    private static String randomKey() {
        byte[] bytes = new byte[KEY_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}

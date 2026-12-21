package com.campus.contest.module.system.migration;

import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 邮箱迁移命令参数和退出码。
 *
 * <p>验证方式：JUnit 5 + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class SysUserEmailMigrationCommandTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void invalidModeReturnsUsageExitCodeWithoutLogging() {
        List<LogEntry> entries = new ArrayList<>();

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[]{"encrypt-all"},
                Map.of(),
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(2);
        assertThat(entries).isEmpty();
    }

    @Test
    void missingKeysReturnsConfigErrorWithoutSecretValues() {
        List<LogEntry> entries = new ArrayList<>();
        Map<String, String> environment = new HashMap<>();
        environment.put("SPRING_DATASOURCE_URL", "jdbc:mysql://127.0.0.1:3306/contest_email_test");

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[]{"encrypt"},
                environment,
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(1);
        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(entry.batch()).isZero();
            assertThat(entry.count()).isZero();
            assertThat(entry.userId()).isNull();
            assertThat(entry.result()).isEqualTo("CONFIG_ERROR");
        });
    }

    @Test
    void missingDatasourceUrlReturnsConfigError() {
        List<LogEntry> entries = new ArrayList<>();
        Map<String, String> environment = new HashMap<>();
        environment.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, randomKey());
        environment.put(EmailFieldCryptoService.INDEX_KEY_ENV, randomKey());

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[]{"verify"},
                environment,
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(1);
        assertThat(entries).singleElement()
                .extracting(LogEntry::result)
                .isEqualTo("CONFIG_ERROR");
    }

    @Test
    void wrongArgumentCountReturnsUsageExitCodeWithoutLogging() {
        List<LogEntry> entries = new ArrayList<>();

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[0],
                Map.of(),
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(2);
        assertThat(entries).isEmpty();
    }

    @Test
    void missingIndexKeyReturnsConfigErrorWithoutLeakingEncryptKey() {
        String encryptKey = randomKey();
        Map<String, String> environment = new HashMap<>();
        environment.put("SPRING_DATASOURCE_URL", "jdbc:mysql://127.0.0.1:3306/contest_email_test");
        environment.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, encryptKey);
        List<LogEntry> entries = new ArrayList<>();

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[]{"verify"},
                environment,
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(1);
        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(entry.result()).isEqualTo("CONFIG_ERROR");
            assertThat(entry.toString()).doesNotContain(encryptKey);
        });
    }

    @Test
    void invalidKeyReturnsConfigErrorWithoutLeakingRawValue() {
        String invalidKey = "not-base64-secret-value";
        Map<String, String> environment = new HashMap<>();
        environment.put("SPRING_DATASOURCE_URL", "jdbc:mysql://127.0.0.1:3306/contest_email_test");
        environment.put(EmailFieldCryptoService.ENCRYPT_KEY_ENV, invalidKey);
        environment.put(EmailFieldCryptoService.INDEX_KEY_ENV, randomKey());
        List<LogEntry> entries = new ArrayList<>();

        int exitCode = SysUserEmailMigrationCommand.run(
                new String[]{"encrypt"},
                environment,
                (batch, count, userId, result) -> entries.add(new LogEntry(batch, count, userId, result))
        );

        assertThat(exitCode).isEqualTo(1);
        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(entry.result()).isEqualTo("CONFIG_ERROR");
            assertThat(entry.toString()).doesNotContain(invalidKey);
        });
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private record LogEntry(int batch, long count, Long userId, String result) {
    }
}

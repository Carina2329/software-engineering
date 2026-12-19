package com.campus.contest.config;

import com.ulisesbocchio.jasyptspringbootstarter.JasyptSpringBootAutoConfiguration;
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor;
import org.jasypt.exceptions.EncryptionOperationNotPossibleException;
import org.jasypt.iv.RandomIvGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JasyptConfigEncryptionTest {

    private static final String ALGORITHM = "PBEWITHHMACSHA512ANDAES_256";
    private static final String IV_GENERATOR = "org.jasypt.iv.RandomIvGenerator";
    private static final int ITERATIONS = 1000;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void applicationYamlActivatesDevThenSecureProfile() throws IOException {
        Object active = property(
                loadYaml("application", "application.yml"),
                "spring.profiles.active"
        );

        assertNotNull(active);

        List<String> profiles = Arrays.stream(active.toString().split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();

        assertEquals(List.of("dev", "secure"), profiles);
    }

    @Test
    void applicationSecureYamlEncryptsDatasourcePasswordWithoutMasterKey() throws IOException {
        List<PropertySource<?>> secureSources =
                loadYaml("application-secure", "application-secure.yml");

        Object password = property(secureSources, "spring.datasource.password");
        assertNotNull(password);
        assertTrue(password.toString().matches("^ENC\\([A-Za-z0-9+/]+={0,2}\\)$"));

        assertNull(property(secureSources, "jasypt.encryptor.password"));
        assertEquals(
                ALGORITHM,
                String.valueOf(property(secureSources, "jasypt.encryptor.algorithm"))
        );
        assertEquals(
                String.valueOf(ITERATIONS),
                String.valueOf(property(
                        secureSources,
                        "jasypt.encryptor.key-obtention-iterations"
                ))
        );
        assertEquals(
                IV_GENERATOR,
                String.valueOf(property(
                        secureSources,
                        "jasypt.encryptor.iv-generator-classname"
                ))
        );

        Object devPassword = property(
                loadYaml("application-dev", "application-dev.yml"),
                "spring.datasource.password"
        );
        assertEquals("${MYSQL_PASSWORD:}", String.valueOf(devPassword));
    }

    @Test
    void secureProfileOverridesDevPlaceholderWithEncryptedPassword(@TempDir Path tempDir)
            throws IOException {
        String masterKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);
        String encrypted = encrypt(plaintext, masterKey);

        Files.writeString(
                tempDir.resolve("application.yml"),
                "spring:\n  profiles:\n    active: dev,secure\n",
                StandardCharsets.UTF_8
        );
        Files.writeString(
                tempDir.resolve("application-dev.yml"),
                "spring:\n  datasource:\n    password: dev-placeholder\n",
                StandardCharsets.UTF_8
        );
        Files.writeString(
                tempDir.resolve("application-secure.yml"),
                "jasypt:\n"
                        + "  encryptor:\n"
                        + "    algorithm: " + ALGORITHM + "\n"
                        + "    key-obtention-iterations: " + ITERATIONS + "\n"
                        + "    iv-generator-classname: " + IV_GENERATOR + "\n"
                        + "spring:\n"
                        + "  datasource:\n"
                        + "    password: " + encrypted + "\n",
                StandardCharsets.UTF_8
        );

        String location = tempDir.toUri().toString();
        if (!location.endsWith("/")) {
            location += "/";
        }

        try (ConfigurableApplicationContext context =
                     new SpringApplicationBuilder(TestBootConfiguration.class)
                             .web(WebApplicationType.NONE)
                             .run(
                                     "--spring.config.location=" + location,
                                     "--spring.profiles.active=dev,secure",
                                     "--jasypt.encryptor.password=" + masterKey
                             )) {
            assertArrayEquals(
                    new String[]{"dev", "secure"},
                    context.getEnvironment().getActiveProfiles()
            );
            assertEquals(plaintext, context.getBean(PasswordProbe.class).password());
        }
    }

    @Test
    void correctMasterKeyStartsContextAndDecryptsDatasourcePassword() {
        String masterKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);
        String encrypted = encrypt(plaintext, masterKey);

        try (AnnotationConfigApplicationContext context =
                     startContext(jasyptProperties(encrypted, masterKey))) {
            assertEquals(
                    plaintext,
                    context.getBean(PasswordProbe.class).password()
            );
        }
    }

    @Test
    void missingMasterKeyFailsStartup() {
        String masterKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);
        String encrypted = encrypt(plaintext, masterKey);

        Exception exception = assertThrows(Exception.class, () -> {
            try (AnnotationConfigApplicationContext ignored =
                         startContext(jasyptProperties(encrypted, null))) {
                // 缺少主密钥时不应进入这里
            }
        });

        String messages = messagesOf(exception);
        assertTrue(messages.contains("jasypt.encryptor.password"), messages);
        assertFalse(messages.contains(masterKey));
        assertFalse(messages.contains(plaintext));
    }

    @Test
    void wrongMasterKeyFailsStartupWithJasyptDecryptionError() {
        String masterKey = randomBase64(32);
        String wrongKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);
        String encrypted = encrypt(plaintext, masterKey);

        Exception exception = assertThrows(Exception.class, () -> {
            try (AnnotationConfigApplicationContext ignored =
                         startContext(jasyptProperties(encrypted, wrongKey))) {
                // 错误主密钥时不应进入这里
            }
        });

        String messages = messagesOf(exception);
        assertTrue(
                hasCause(exception, EncryptionOperationNotPossibleException.class)
                        || messages.contains("Unable to decrypt property"),
                messages
        );
        assertFalse(messages.contains(masterKey));
        assertFalse(messages.contains(wrongKey));
        assertFalse(messages.contains(plaintext));
    }

    @Test
    void encryptionUsesRandomizedCiphertext() {
        String masterKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);

        String first = encrypt(plaintext, masterKey);
        String second = encrypt(plaintext, masterKey);

        assertNotEquals(first, second);
        assertTrue(first.startsWith("ENC("));
        assertTrue(second.startsWith("ENC("));
    }

    @Test
    void mysqlPasswordDoesNotOverrideEncryptedDatasourcePassword(@TempDir Path tempDir)
            throws IOException {
        String masterKey = randomBase64(32);
        String encryptedPlaintext = "test-db-" + randomBase64(12);
        String mysqlPassword = "docker-mysql-" + randomBase64(12);
        writeProfileConfig(tempDir, encrypt(encryptedPlaintext, masterKey));

        Map<String, Object> environment = new HashMap<>();
        environment.put("MYSQL_PASSWORD", mysqlPassword);
        environment.put("JASYPT_ENCRYPTOR_PASSWORD", masterKey);

        try (ConfigurableApplicationContext context =
                     startWithEnvironment(tempDir, environment)) {
            assertEquals(
                    encryptedPlaintext,
                    context.getBean(PasswordProbe.class).password()
            );
        }
    }

    @Test
    void mysqlPasswordDoesNotBypassMissingJasyptKey(@TempDir Path tempDir)
            throws IOException {
        String masterKey = randomBase64(32);
        String plaintext = "test-db-" + randomBase64(12);
        String mysqlPassword = "docker-mysql-" + randomBase64(12);
        writeProfileConfig(tempDir, encrypt(plaintext, masterKey));

        Map<String, Object> environment = new HashMap<>();
        environment.put("MYSQL_PASSWORD", mysqlPassword);

        Exception exception = assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ignored =
                         startWithEnvironment(tempDir, environment)) {
                // 缺少主密钥时不应进入这里
            }
        });

        String messages = messagesOf(exception);
        assertTrue(messages.contains("jasypt.encryptor.password"), messages);
        assertFalse(messages.contains(masterKey));
        assertFalse(messages.contains(plaintext));
        assertFalse(messages.contains(mysqlPassword));
    }

    @Test
    void springDatasourcePasswordCanTemporarilyOverrideEncryptedPassword(
            @TempDir Path tempDir
    ) throws IOException {
        String masterKey = randomBase64(32);
        String encryptedPlaintext = "test-db-" + randomBase64(12);
        String overridePassword = "temp-db-" + randomBase64(12);
        writeProfileConfig(tempDir, encrypt(encryptedPlaintext, masterKey));

        Map<String, Object> environment = new HashMap<>();
        environment.put("JASYPT_ENCRYPTOR_PASSWORD", masterKey);
        environment.put("SPRING_DATASOURCE_PASSWORD", overridePassword);

        try (ConfigurableApplicationContext context =
                     startWithEnvironment(tempDir, environment)) {
            assertEquals(
                    overridePassword,
                    context.getBean(PasswordProbe.class).password()
            );
        }
    }

    private static void writeProfileConfig(Path tempDir, String encryptedPassword)
            throws IOException {
        Files.writeString(
                tempDir.resolve("application.yml"),
                "spring:\n  profiles:\n    active: dev,secure\n",
                StandardCharsets.UTF_8
        );
        Files.writeString(
                tempDir.resolve("application-dev.yml"),
                "spring:\n  datasource:\n    password: ${MYSQL_PASSWORD:}\n",
                StandardCharsets.UTF_8
        );
        Files.writeString(
                tempDir.resolve("application-secure.yml"),
                "jasypt:\n"
                        + "  encryptor:\n"
                        + "    algorithm: " + ALGORITHM + "\n"
                        + "    key-obtention-iterations: " + ITERATIONS + "\n"
                        + "    iv-generator-classname: " + IV_GENERATOR + "\n"
                        + "spring:\n"
                        + "  datasource:\n"
                        + "    password: " + encryptedPassword + "\n",
                StandardCharsets.UTF_8
        );
    }

    private static ConfigurableApplicationContext startWithEnvironment(
            Path configDir,
            Map<String, Object> environmentVariables
    ) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().addFirst(
                new SystemEnvironmentPropertySource(
                        "test-environment",
                        environmentVariables
                )
        );

        String location = configDir.toUri().toString();
        if (!location.endsWith("/")) {
            location += "/";
        }

        return new SpringApplicationBuilder(TestBootConfiguration.class)
                .environment(environment)
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.config.location=" + location,
                        "--spring.profiles.active=dev,secure"
                );
    }

    private static AnnotationConfigApplicationContext startContext(
            Map<String, Object> properties
    ) {
        AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext();
        ConfigurableEnvironment environment = context.getEnvironment();
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().remove(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME
        );
        environment.getPropertySources().addFirst(
                new MapPropertySource("test-config", properties)
        );

        try {
            context.register(
                    JasyptSpringBootAutoConfiguration.class,
                    PasswordProbeConfiguration.class
            );
            context.refresh();
            return context;
        } catch (RuntimeException exception) {
            try {
                context.close();
            } catch (RuntimeException ignored) {
                // 保留原始启动异常
            }
            throw exception;
        }
    }

    private static Map<String, Object> jasyptProperties(
            String encryptedPassword,
            String masterKey
    ) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("spring.datasource.password", encryptedPassword);
        properties.put("jasypt.encryptor.algorithm", ALGORITHM);
        properties.put(
                "jasypt.encryptor.key-obtention-iterations",
                String.valueOf(ITERATIONS)
        );
        properties.put(
                "jasypt.encryptor.iv-generator-classname",
                IV_GENERATOR
        );
        if (masterKey != null) {
            properties.put("jasypt.encryptor.password", masterKey);
        }
        return properties;
    }

    private static String encrypt(String plaintext, String masterKey) {
        StandardPBEStringEncryptor encryptor = new StandardPBEStringEncryptor();
        encryptor.setPassword(masterKey);
        encryptor.setAlgorithm(ALGORITHM);
        encryptor.setIvGenerator(new RandomIvGenerator());
        encryptor.setKeyObtentionIterations(ITERATIONS);
        return "ENC(" + encryptor.encrypt(plaintext) + ")";
    }

    private static List<PropertySource<?>> loadYaml(String name, String resource)
            throws IOException {
        return new YamlPropertySourceLoader()
                .load(name, new ClassPathResource(resource));
    }

    private static Object property(
            List<PropertySource<?>> sources,
            String key
    ) {
        return sources.stream()
                .map(source -> source.getProperty(key))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static String randomBase64(int byteCount) {
        byte[] bytes = new byte[byteCount];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static boolean hasCause(
            Throwable throwable,
            Class<? extends Throwable> type
    ) {
        Throwable current = throwable;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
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

    record PasswordProbe(String password) {
    }

    @Configuration(proxyBeanMethods = false)
    static class PasswordProbeConfiguration {

        @Bean
        PasswordProbe passwordProbe(Environment environment) {
            return new PasswordProbe(
                    environment.getProperty("spring.datasource.password")
            );
        }
    }

    @SpringBootConfiguration
    @Import(JasyptSpringBootAutoConfiguration.class)
    static class TestBootConfiguration {

        @Bean
        PasswordProbe passwordProbe(Environment environment) {
            return new PasswordProbe(
                    environment.getProperty("spring.datasource.password")
            );
        }
    }
}

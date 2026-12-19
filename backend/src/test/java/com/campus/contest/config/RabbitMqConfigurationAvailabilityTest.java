package com.campus.contest.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 防止 RabbitMQ 拓扑启动所需属性只存在于开发者本机环境变量中。
 */
class RabbitMqConfigurationAvailabilityTest {

    @Test
    void applicationYamlDefinesRetryRoutingKey() throws IOException {
        List<PropertySource<?>> sources = loadApplicationYaml();
        Object retryRoutingKey = property(sources, "app.mail.queue.retry-routing-key");

        assertNotNull(
                retryRoutingKey,
                "application.yml 必须配置 app.mail.queue.retry-routing-key"
        );
        assertFalse(retryRoutingKey.toString().isBlank());
    }

    @Test
    void applicationYamlFixesSingleListenerConcurrencyAndManualAck() throws IOException {
        List<PropertySource<?>> sources = loadApplicationYaml();

        assertEquals("1", String.valueOf(property(
                sources, "spring.rabbitmq.listener.simple.concurrency")));
        assertEquals("1", String.valueOf(property(
                sources, "spring.rabbitmq.listener.simple.max-concurrency")));
        assertEquals("3", String.valueOf(property(
                sources, "spring.rabbitmq.listener.simple.prefetch")));
        assertEquals("manual", String.valueOf(property(
                sources, "spring.rabbitmq.listener.simple.acknowledge-mode")));
        assertEquals("false", String.valueOf(property(
                sources, "spring.rabbitmq.listener.simple.default-requeue-rejected")));
        assertEquals("correlated", String.valueOf(property(
                sources, "spring.rabbitmq.publisher-confirm-type")));
        assertEquals("true", String.valueOf(property(
                sources, "spring.rabbitmq.publisher-returns")));
    }

    private List<PropertySource<?>> loadApplicationYaml() throws IOException {
        return new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
    }

    private Object property(List<PropertySource<?>> sources, String key) {
        return sources.stream()
                .map(source -> source.getProperty(key))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }
}

package com.campus.contest.ai.client;

import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容 Embedding 客户端（Xinference / TEI 暴露的 BGE-M3）。
 */
@Slf4j
@Component
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleEmbeddingClient(AiProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", properties.getEmbedModel());
            body.put("input", texts);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(join(properties.getEmbedBaseUrl(), "/embeddings")))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
            if (StringUtils.hasText(properties.getEmbedApiKey())) {
                builder.header("Authorization", "Bearer " + properties.getEmbedApiKey());
            }
            HttpResponse<String> response = httpClient.send(
                    builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("embedding service returned non-2xx status={}", response.statusCode());
                throw unavailable();
            }
            return parse(response.body(), texts.size());
        } catch (BizException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception exception) {
            log.warn("embedding call failed: {}", exception.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private List<float[]> parse(String raw, int expected) throws Exception {
        JsonNode root = objectMapper.readTree(raw);
        JsonNode data = root.path("data");
        if (!data.isArray()) {
            throw unavailable();
        }
        List<float[]> result = new ArrayList<>();
        for (int index = 0; index < expected; index++) {
            JsonNode item = index < data.size() ? data.get(index) : null;
            JsonNode embedding = item == null ? null : item.path("embedding");
            if (embedding == null || !embedding.isArray()) {
                throw unavailable();
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = (float) embedding.get(i).asDouble();
            }
            result.add(vector);
        }
        return result;
    }

    private static String join(String baseUrl, String path) {
        String base = baseUrl == null ? "http://127.0.0.1:9997/v1" : baseUrl;
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }

    private static BizException unavailable() {
        return new BizException(
                ErrorCode.AI_SERVICE_UNAVAILABLE.getCode(),
                ErrorCode.AI_SERVICE_UNAVAILABLE.getMessage()
        );
    }
}

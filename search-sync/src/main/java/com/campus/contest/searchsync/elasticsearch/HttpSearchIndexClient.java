package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.config.SyncSettings;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class HttpSearchIndexClient
        implements SearchIndexClient, MutableSearchIndexClient {

    /** ES 请求的 JSON Content-Type。 */
    private static final String JSON = "application/json";
    /** bulk 接口要求的 NDJSON Content-Type：每行一条 action，再一行一条文档。 */
    private static final String NDJSON = "application/x-ndjson";
    /** 错误响应体只截取前 2000 字符，避免异常日志无限增长或泄露过多响应内容。 */
    private static final int ERROR_BODY_LIMIT = 2000;

    /** 允许配置多个 ES 节点地址；一个连接失败时按顺序尝试下一个。 */
    private final List<String> baseUris;
    /** 单次 ES HTTP 请求超时时间。 */
    private final Duration requestTimeout;
    /** 可选 Basic 认证头；未配置 ES 用户名时为 null。 */
    private final String authorization;
    /** JDK 自带 HttpClient，search-sync 不依赖 Spring Web 即可访问 ES。 */
    private final HttpClient httpClient;
    /** 与 ES mapping 对齐的 Jackson ObjectMapper（SNAKE_CASE + JavaTimeModule）。 */
    private final ObjectMapper mapper;

    /** 根据统一配置创建 ES HTTP 客户端；只建立客户端配置，不在此处发网络请求。 */
    public HttpSearchIndexClient(SyncSettings settings) {
        this.baseUris = settings.getElasticsearchUris();
        this.requestTimeout = settings.getRequestTimeout();
        this.authorization = basicAuthorization(
                settings.getElasticsearchUsername(),
                settings.getElasticsearchPassword()
        );
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(settings.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.mapper = JsonSupport.mapper();
    }

    @Override
    /** 请求 ES 根路径，确认至少有一个节点可连接。 */
    public boolean ping() {
        Response response = request("GET", "/", null, null);
        return response.statusCode() >= 200 && response.statusCode() < 300;
    }

    @Override
    /** HEAD 索引；404 表示不存在，其他非 2xx 视为错误。 */
    public boolean indexExists(String index) {
        Response response = request("HEAD", path(index), null, null);
        if (response.statusCode() == 404) {
            return false;
        }
        requireSuccess(response, "check index " + index);
        return true;
    }

    @Override
    /** 查询 alias 指向的全部物理索引；alias 不存在时返回空列表。 */
    public List<String> resolveAlias(String alias) {
        Response response = request(
                "GET",
                "/_alias/" + encode(alias),
                null,
                null
        );
        if (response.statusCode() == 404) {
            return List.of();
        }
        requireSuccess(response, "resolve alias " + alias);
        try {
            JsonNode root = mapper.readTree(response.body());
            List<String> indices = new ArrayList<>();
            root.fieldNames().forEachRemaining(indices::add);
            indices.sort(String::compareTo);
            return List.copyOf(indices);
        } catch (IOException exception) {
            throw new IllegalStateException("Invalid alias response from Elasticsearch", exception);
        }
    }

    @Override
    /** 用冻结 mapping JSON 创建版本化物理索引。 */
    public void createIndex(String index, String definitionJson) {
        requireSuccess(
                request("PUT", path(index), definitionJson, JSON),
                "create index " + index
        );
    }

    @Override
    public void addAlias(String index, String alias) {
        ObjectNode payload = mapper.createObjectNode();
        ArrayNode actions = payload.putArray("actions");
        actions.addObject()
                .putObject("add")
                .put("index", index)
                .put("alias", alias);
        requireSuccess(
                request("POST", "/_aliases", writeJson(payload), JSON),
                "add alias " + alias
        );
    }

    @Override
    /**
     * 使用 NDJSON 批量写入文档，每条文档的 _id 都是 edition_id。
     * HTTP 200 仍可能包含逐条 item error，因此必须检查 errors 字段。
     */
    public void bulkIndex(String index, List<ContestSearchDocument> documents) {
        if (documents.isEmpty()) {
            return;
        }
        StringBuilder body = new StringBuilder();
        try {
            for (ContestSearchDocument document : documents) {
                Map<String, Object> action = new LinkedHashMap<>();
                action.put("index", Map.of(
                        "_index", index,
                        "_id", document.editionId()
                ));
                body.append(mapper.writeValueAsString(action)).append('\n');
                body.append(mapper.writeValueAsString(document)).append('\n');
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to serialize bulk documents", exception);
        }

        Response response = request(
                "POST",
                "/" + encode(index) + "/_bulk?refresh=false",
                body.toString(),
                NDJSON
        );
        requireSuccess(response, "bulk index " + index);
        inspectBulkErrors(response.body());
    }

    @Override
    /** 单文档增量写入复用 bulk，保证全量和增量使用同一写入口。 */
    public void upsertDocument(String index, ContestSearchDocument document) {
        bulkIndex(index, List.of(document));
    }

    @Override
    /** 删除不存在文档视为成功，便于失败批次安全重放。 */
    public void deleteDocument(String index, String editionId) {
        Response response = request(
                "DELETE",
                "/" + encode(index) + "/_doc/" + encode(editionId),
                null,
                null
        );
        if (response.statusCode() != 404) {
            requireSuccess(response, "delete document " + editionId + " from " + index);
        }
    }

    @Override
    /** 强制刷新，使紧随其后的 count 能反映刚写入的文档。 */
    public void refresh(String index) {
        requireSuccess(
                request("POST", "/" + encode(index) + "/_refresh", null, JSON),
                "refresh index " + index
        );
    }

    @Override
    /** 获取物理索引文档数，用于全量收敛和 alias 切换前校验。 */
    public long count(String index) {
        Response response = request(
                "GET",
                "/" + encode(index) + "/_count",
                null,
                null
        );
        requireSuccess(response, "count index " + index);
        try {
            return mapper.readTree(response.body()).path("count").asLong(-1);
        } catch (IOException exception) {
            throw new IllegalStateException("Invalid count response from Elasticsearch", exception);
        }
    }

    @Override
    /**
     * 在一个 _aliases actions 请求中移除旧索引并添加新索引。
     * alias 切换应尽量原子完成，避免查询端同时看到新旧两个索引。
     */
    public void switchAlias(String alias, String newIndex, List<String> oldIndices) {
        ObjectNode payload = mapper.createObjectNode();
        ArrayNode actions = payload.putArray("actions");
        for (String oldIndex : oldIndices) {
            if (!oldIndex.equals(newIndex)) {
                actions.addObject()
                        .putObject("remove")
                        .put("index", oldIndex)
                        .put("alias", alias);
            }
        }
        actions.addObject()
                .putObject("add")
                .put("index", newIndex)
                .put("alias", alias);
        requireSuccess(
                request("POST", "/_aliases", writeJson(payload), JSON),
                "switch alias " + alias
        );
    }

    @Override
    /** 删除版本化物理索引；404 表示此前已删除。 */
    public void deleteIndex(String index) {
        Response response = request("DELETE", path(index), null, null);
        if (response.statusCode() != 404) {
            requireSuccess(response, "delete index " + index);
        }
    }

    /** bulk 响应逐项检查，最多收集 5 条错误用于快速排障。 */
    private void inspectBulkErrors(String body) {
        try {
            JsonNode root = mapper.readTree(body);
            if (!root.path("errors").asBoolean(false)) {
                return;
            }
            List<String> failures = new ArrayList<>();
            for (JsonNode item : root.path("items")) {
                JsonNode result = item.elements().hasNext()
                        ? item.elements().next()
                        : null;
                if (result != null && result.has("error")) {
                    failures.add(result.path("_id").asText() + ": "
                            + result.path("error").path("reason").asText());
                }
                if (failures.size() == 5) {
                    break;
                }
            }
            throw new IllegalStateException(
                    "Elasticsearch bulk returned errors; first failures: "
                            + String.join("; ", failures)
            );
        } catch (IOException exception) {
            throw new IllegalStateException("Invalid bulk response from Elasticsearch", exception);
        }
    }

    /**
     * 统一 HTTP 调用：按配置的多个 URI 依次尝试，设置认证、Content-Type、
     * body 和请求超时。所有索引操作最终都走这里。
     */
    private Response request(
            String method,
            String path,
            String body,
            String contentType
    ) {
        RuntimeException lastFailure = null;
        for (String baseUri : baseUris) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(URI.create(baseUri + path))
                        .timeout(requestTimeout)
                        .header("Accept", JSON);
                if (authorization != null) {
                    builder.header("Authorization", authorization);
                }
                if (contentType != null) {
                    builder.header("Content-Type", contentType);
                }
                builder.method(
                        method,
                        body == null
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)
                );
                HttpResponse<String> response = httpClient.send(
                        builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
                );
                return new Response(response.statusCode(), response.body());
            } catch (IOException exception) {
                lastFailure = new IllegalStateException(
                        "Failed to connect to Elasticsearch at " + baseUri,
                        exception
                );
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while calling Elasticsearch", exception);
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        throw new IllegalStateException("No Elasticsearch URI is configured");
    }

    /** 非 2xx 转成带动作名和截断响应体的异常，避免日志无限增长。 */
    private void requireSuccess(Response response, String action) {
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return;
        }
        String body = response.body() == null ? "" : response.body();
        if (body.length() > ERROR_BODY_LIMIT) {
            body = body.substring(0, ERROR_BODY_LIMIT);
        }
        throw new IllegalStateException(
                "Elasticsearch " + action + " failed with HTTP "
                        + response.statusCode() + ": " + body
        );
    }

    /** 将索引名编码为 URL 路径，例如 indexName → /indexName。 */
    private String path(String index) {
        return "/" + encode(index);
    }

    /** 对路径片段做 URL 编码，避免特殊字符破坏请求路径。 */
    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 把 Jackson JsonNode 序列化为字符串，供 _aliases 等 JSON 请求体使用。 */
    private String writeJson(JsonNode value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to serialize Elasticsearch request", exception);
        }
    }

    /** ES 基础认证可选；未配置用户名时不发送 Authorization。 */
    private String basicAuthorization(String username, String password) {
        if (username == null) {
            return null;
        }
        String credentials = username + ":" + (password == null ? "" : password);
        return "Basic " + Base64.getEncoder().encodeToString(
                credentials.getBytes(StandardCharsets.UTF_8)
        );
    }

    /** HTTP 状态码和响应体的简单封装，便于统一判断成功/失败。 */
    private record Response(int statusCode, String body) {
    }
}

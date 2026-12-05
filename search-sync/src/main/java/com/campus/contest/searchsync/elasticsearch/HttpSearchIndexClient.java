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

    private static final String JSON = "application/json";
    private static final String NDJSON = "application/x-ndjson";
    private static final int ERROR_BODY_LIMIT = 2000;

    private final List<String> baseUris;
    private final Duration requestTimeout;
    private final String authorization;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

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
    public boolean ping() {
        Response response = request("GET", "/", null, null);
        return response.statusCode() >= 200 && response.statusCode() < 300;
    }

    @Override
    public boolean indexExists(String index) {
        Response response = request("HEAD", path(index), null, null);
        if (response.statusCode() == 404) {
            return false;
        }
        requireSuccess(response, "check index " + index);
        return true;
    }

    @Override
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
    public void upsertDocument(String index, ContestSearchDocument document) {
        bulkIndex(index, List.of(document));
    }

    @Override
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
    public void refresh(String index) {
        requireSuccess(
                request("POST", "/" + encode(index) + "/_refresh", null, JSON),
                "refresh index " + index
        );
    }

    @Override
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
    public void deleteIndex(String index) {
        Response response = request("DELETE", path(index), null, null);
        if (response.statusCode() != 404) {
            requireSuccess(response, "delete index " + index);
        }
    }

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

    private String path(String index) {
        return "/" + encode(index);
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String writeJson(JsonNode value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to serialize Elasticsearch request", exception);
        }
    }

    private String basicAuthorization(String username, String password) {
        if (username == null) {
            return null;
        }
        String credentials = username + ":" + (password == null ? "" : password);
        return "Basic " + Base64.getEncoder().encodeToString(
                credentials.getBytes(StandardCharsets.UTF_8)
        );
    }

    private record Response(int statusCode, String body) {
    }
}

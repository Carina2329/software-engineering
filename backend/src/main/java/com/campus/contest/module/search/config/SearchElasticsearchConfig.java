package com.campus.contest.module.search.config;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 检索专用 Elasticsearch 客户端。
 *
 * 只依赖已经合入的 elasticsearch-java 与公共配置，不修改公共 pom 或配置文件。
 */
@Configuration
public class SearchElasticsearchConfig {

    @Bean(destroyMethod = "close")
    public ElasticsearchTransport searchElasticsearchTransport(
            SearchElasticsearchProperties properties
    ) {
        List<HttpHost> hosts = properties.getUris().stream()
                .map(HttpHost::create)
                .toList();
        RestClient restClient = RestClient.builder(hosts.toArray(new HttpHost[0]))
                .setRequestConfigCallback(config -> config
                        .setConnectTimeout((int) properties.getConnectTimeout().toMillis())
                        .setSocketTimeout((int) properties.getSocketTimeout().toMillis()))
                .build();
        ObjectMapper objectMapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return new RestClientTransport(restClient, new JacksonJsonpMapper(objectMapper));
    }

    @Bean
    public ElasticsearchClient searchElasticsearchClient(ElasticsearchTransport transport) {
        return new ElasticsearchClient(transport);
    }
}

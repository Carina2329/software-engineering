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

    /**
     * 创建 ES 传输层。
     *
     * <p>底层使用 RestClient，JacksonJsonpMapper 负责 Java API Client 的 JSON
     * 编解码。这里关闭未知字段报错，是为了兼容 ES 文档后续增加非搜索字段的
     * 小版本演进；真正能写入哪些字段仍由 mapping strict 控制。</p>
     */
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

    /** 在共享 Transport 上创建类型安全 ElasticsearchClient，供 Gateway 注入。 */
    @Bean
    public ElasticsearchClient searchElasticsearchClient(ElasticsearchTransport transport) {
        return new ElasticsearchClient(transport);
    }
}

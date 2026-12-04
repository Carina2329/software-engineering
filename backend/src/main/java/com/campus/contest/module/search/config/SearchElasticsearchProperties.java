package com.campus.contest.module.search.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 全文检索 Elasticsearch 公共配置，读取 application.yml 中已合入的 app.search.elasticsearch。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.search.elasticsearch")
public class SearchElasticsearchProperties {

    private List<String> uris = new ArrayList<>(List.of("http://127.0.0.1:9200"));
    private String alias = "contest_search_live";
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration socketTimeout = Duration.ofSeconds(10);
    private Duration queryTimeout = Duration.ofSeconds(5);
}

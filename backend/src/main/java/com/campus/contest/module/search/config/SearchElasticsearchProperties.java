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

    /** Elasticsearch 节点地址；开发环境通常只有一个。 */
    private List<String> uris = new ArrayList<>(List.of("http://127.0.0.1:9200"));
    /** 后端查询使用的稳定别名，不直接依赖版本化物理索引名。 */
    private String alias = "contest_search_live";
    /** 建立 TCP 连接的最长时间。 */
    private Duration connectTimeout = Duration.ofSeconds(3);
    /** 单次 HTTP 读写的 socket 超时。 */
    private Duration socketTimeout = Duration.ofSeconds(10);
    /** 传给 ES 查询请求的业务超时。 */
    private Duration queryTimeout = Duration.ofSeconds(5);
}

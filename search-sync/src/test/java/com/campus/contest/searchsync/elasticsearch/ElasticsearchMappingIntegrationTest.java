package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.config.SyncSettings;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.service.MappingDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 ES 集成测试（只有设置 RUN_SEARCH_ES_TESTS=true 才执行）。
 *
 * <p>用随机物理索引和随机别名隔离测试数据，验证 IK mapping、strict 字段、
 * bulk 写入、refresh/count 和别名解析全部可用，最后删除测试索引。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_SEARCH_ES_TESTS", matches = "true")
class ElasticsearchMappingIntegrationTest {

    /** 建隔离索引→绑定别名→bulk 写入中文文档→refresh→count=1→别名能解析→清理。 */
    @Test
    void createsStrictIkIndexBulkIndexesAndResolvesAlias() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String index = "contest_search_v1_it_" + suffix;
        String alias = "contest_search_it_" + suffix;
        String uri = System.getenv().getOrDefault(
                "SEARCH_ELASTICSEARCH_URIS",
                "http://127.0.0.1:9200"
        );
        SyncSettings settings = new SyncSettings(
                "jdbc:mysql://localhost/contest_db",
                "root",
                "unused",
                List.of(uri),
                System.getenv("SEARCH_ES_USERNAME"),
                System.getenv("SEARCH_ES_PASSWORD"),
                alias,
                Duration.ofSeconds(3),
                Duration.ofSeconds(10),
                100,
                false
        );
        HttpSearchIndexClient client = new HttpSearchIndexClient(settings);
        assertThat(client.ping()).isTrue();
        try {
            client.createIndex(index, MappingDefinition.load());
            client.addAlias(index, alias);
            ContestSearchDocument document = new ContestSearchDocument(
                    "2001",
                    "1001",
                    "全国大学生数学建模竞赛",
                    "CUMCM",
                    "MATH_MODELING",
                    "数学建模类",
                    "NATIONAL",
                    "中国工业与应用数学学会",
                    "面向高校学生的数学建模实践竞赛。",
                    "2026 年全国大学生数学建模竞赛",
                    2026,
                    "REGISTERING",
                    "PUBLIC",
                    "5001",
                    null,
                    null,
                    OffsetDateTime.parse("2026-09-10T23:59:59+08:00"),
                    OffsetDateTime.parse("2026-09-20T23:59:59+08:00"),
                    OffsetDateTime.parse("2026-12-03T10:00:00+08:00"),
                    Map.of(
                            "input",
                            List.of("全国大学生数学建模竞赛", "2026 年全国大学生数学建模竞赛"),
                            "weight",
                            10
                    )
            );

            client.bulkIndex(index, List.of(document));
            client.refresh(index);

            assertThat(client.count(index)).isEqualTo(1);
            assertThat(client.resolveAlias(alias)).containsExactly(index);
        } finally {
            client.deleteIndex(index);
        }
    }
}

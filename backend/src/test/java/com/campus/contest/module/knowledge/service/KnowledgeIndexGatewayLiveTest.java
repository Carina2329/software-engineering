package com.campus.contest.module.knowledge.service;

import com.campus.contest.ai.client.EmbeddingClient;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.module.contest.mapper.ContestAccessCriteria;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.knowledge.entity.KnowledgeDocDO;
import com.campus.contest.module.knowledge.enums.KnowledgeDocStatus;
import com.campus.contest.module.knowledge.mapper.KnowledgeChunkMapper;
import com.campus.contest.module.knowledge.mapper.KnowledgeDocMapper;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.search.config.SearchElasticsearchConfig;
import com.campus.contest.module.search.config.SearchElasticsearchProperties;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 真实 Elasticsearch 的知识库发布一致性测试。
 *
 * <p>默认不执行，设置 {@code RUN_KNOWLEDGE_ES_TESTS=true} 且本机 ES 已安装 IK
 * 插件时运行；使用独立索引前缀，不触碰线上索引。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_KNOWLEDGE_ES_TESTS", matches = "true")
@SpringBootTest(
        classes = KnowledgeIndexGatewayLiveTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "app.ai.knowledge.index=contest_kb_chunks_livetest",
                "app.ai.knowledge.alias=kb_chunk_live_livetest",
                "app.search.elasticsearch.uris=http://127.0.0.1:9200"
        }
)
class KnowledgeIndexGatewayLiveTest {

    private static final int EMBED_DIMENSION = 1024;

    @Autowired
    private KnowledgeIndexGateway gateway;
    @Autowired
    private AiProperties properties;

    @AfterEach
    void cleanup() {
        for (String docKey : List.of("base", "0", "11", "21", "22")) {
            gateway.deleteIndex(gateway.stagingIndexName(docKey));
        }
    }

    @Test
    void stagingIsInvisibleUntilSwitchAndOldVersionIsSearchableBeforeIt() {
        cleanup();
        String base = gateway.createStagingIndex("base");
        gateway.bulkIndex(base, List.of(indexDoc("0#1#1", "0", "旧报名规则：报名截止时间为 1 月 14 日")));
        gateway.markPublished(base, List.of("0"));
        gateway.switchAliasTo(base);

        String staging = gateway.createStagingIndex("11");
        gateway.bulkIndex(staging, List.of(indexDoc("11#1#1", "11", "新报名规则：报名截止时间为 1 月 20 日")));

        // staging 已完成写入但未发布：旧版本仍可检索，新版本不可检索。
        assertThat(searchDocIds("报名截止")).containsExactly("0");

        gateway.copyFromAlias(staging, "11");
        gateway.markPublished(staging, List.of("11"));
        gateway.switchAliasTo(staging);
        assertThat(searchDocIds("报名截止")).containsExactlyInAnyOrder("0", "11");

        // 旧版本先归档再删除后，只剩新版本可检索。
        gateway.markArchived(staging, List.of("0"));
        gateway.deleteByDocIds(staging, List.of("0"));
        assertThat(searchDocIds("报名截止")).containsExactly("11");
    }

    @Test
    void concurrentPublishesOfDifferentDocumentsBothRemainSearchableInRealElasticsearch() {
        cleanup();
        String base = gateway.createStagingIndex("0");
        gateway.bulkIndex(base, List.of(indexDoc("0#1#1", "0", "报名规则零：教师上限 2 人")));
        gateway.markPublished(base, List.of("0"));
        gateway.switchAliasTo(base);
        gateway.createStagingIndex("21");
        gateway.bulkIndex(gateway.stagingIndexName("21"),
                List.of(indexDoc("21#1#1", "21", "报名规则二十一：每队 3 到 5 人")));
        gateway.createStagingIndex("22");
        gateway.bulkIndex(gateway.stagingIndexName("22"),
                List.of(indexDoc("22#1#1", "22", "报名规则二十二：截止 1 月 20 日")));

        KnowledgeIngestService service = new KnowledgeIngestService(
                properties,
                new KnowledgeChunker(),
                mock(EmbeddingClient.class),
                gateway,
                mock(KnowledgeDocMapper.class),
                mock(KnowledgeChunkMapper.class),
                mock(ContestEditionMapper.class),
                mock(StorageService.class),
                Clock.fixed(Instant.parse("2026-12-19T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
        KnowledgeDocDO first = readyDoc(21L);
        KnowledgeDocDO second = readyDoc(22L);
        Thread t1 = new Thread(() -> service.publish(first, List.of()));
        Thread t2 = new Thread(() -> service.publish(second, List.of()));
        t1.start();
        t2.start();
        join(t1, t2);

        // 后发布者从先发布者切换后的 live 快照复制，两个文档都不会被覆盖。
        assertThat(searchDocIds("报名规则")).containsExactlyInAnyOrder("0", "21", "22");
        assertThat(first.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        assertThat(second.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
    }

    private List<String> searchDocIds(String keyword) {
        KnowledgeSearchQuery query = new KnowledgeSearchQuery(
                keyword, List.of(), new ContestAccessCriteria(), null, null, 10);
        return gateway.search(query).bm25Hits().stream()
                .map(hit -> String.valueOf(hit.docId()))
                .distinct()
                .toList();
    }

    private static KnowledgeDocDO readyDoc(long id) {
        KnowledgeDocDO doc = new KnowledgeDocDO();
        doc.setId(id);
        doc.setStatus(KnowledgeDocStatus.READY.name());
        return doc;
    }

    private static KnowledgeIndexDocument indexDoc(String chunkId, String docId, String content) {
        return new KnowledgeIndexDocument(
                chunkId, docId, 1, 1, "报名规则", null, null, content,
                Collections.nCopies(EMBED_DIMENSION, 0.1f),
                "GLOBAL", null, null, null, null, null,
                "READY", "PUBLIC", null, null
        );
    }

    private static void join(Thread first, Thread second) {
        try {
            first.join();
            second.join();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
            "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"
    })
    @Import({
            AiProperties.class,
            SearchElasticsearchProperties.class,
            SearchElasticsearchConfig.class,
            ElasticsearchKnowledgeIndexGateway.class
    })
    static class TestApplication {
    }
}

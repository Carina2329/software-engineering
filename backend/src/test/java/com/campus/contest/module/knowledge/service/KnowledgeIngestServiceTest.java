package com.campus.contest.module.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.campus.contest.ai.client.EmbeddingClient;
import com.campus.contest.ai.config.AiProperties;
import com.campus.contest.common.BizException;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.knowledge.entity.KnowledgeChunkDO;
import com.campus.contest.module.knowledge.entity.KnowledgeDocDO;
import com.campus.contest.module.knowledge.enums.KnowledgeDocStatus;
import com.campus.contest.module.knowledge.mapper.KnowledgeChunkMapper;
import com.campus.contest.module.knowledge.mapper.KnowledgeDocMapper;
import com.campus.contest.module.knowledge.model.BulkIndexResult;
import com.campus.contest.module.knowledge.model.IndexVerifyResult;
import com.campus.contest.module.knowledge.model.KnowledgeIndexDocument;
import com.campus.contest.module.knowledge.model.KnowledgeIngestCommand;
import com.campus.contest.module.knowledge.model.KnowledgeSearchQuery;
import com.campus.contest.module.knowledge.model.KnowledgeSearchResult;
import com.campus.contest.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeIngestServiceTest {

    private static final String STAGING = "kb-staging-11";

    @Mock
    private AiProperties properties;
    @Mock
    private EmbeddingClient embeddingClient;
    @Mock
    private KnowledgeIndexGateway indexGateway;
    @Mock
    private KnowledgeDocMapper docMapper;
    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ContestEditionMapper editionMapper;
    @Mock
    private StorageService storageService;

    private KnowledgeIngestService service;

    @BeforeEach
    void setUp() {
        lenient().when(properties.getChunkSize()).thenReturn(500);
        lenient().when(properties.getChunkOverlap()).thenReturn(50);
        lenient().when(storageService.type()).thenReturn(1);
        lenient().when(indexGateway.createStagingIndex(anyString())).thenReturn(STAGING);
        lenient().when(indexGateway.stagingIndexName(anyString()))
                .thenAnswer(invocation -> "kb-staging-" + invocation.getArgument(0));
        lenient().when(indexGateway.currentAliasIndex()).thenReturn("kb-old");
        service = new KnowledgeIngestService(
                properties,
                new KnowledgeChunker(),
                embeddingClient,
                indexGateway,
                docMapper,
                chunkMapper,
                editionMapper,
                storageService,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
    }

    @Test
    void ingests_markdown_publishes_and_verifies_es_ids(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n第一条 报名截止时间为 2027 年 1 月 14 日 23:59。\n第二条 每队不超过 5 人。\n",
                StandardCharsets.UTF_8);
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(10L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> new float[]{0.1f, 0.2f}).toList();
        });
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        KnowledgeDocDO doc = service.ingest(command);

        assertThat(doc.getId()).isEqualTo(10L);
        assertThat(doc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        assertThat(doc.getVersion()).isEqualTo(1);
        assertThat(doc.getStorageType()).isEqualTo("local");
        assertThat(doc.getStoragePath()).startsWith("ai/knowledge/");
        assertThat(doc.getPublishedAt()).isNotNull();
        verify(storageService).write(any(String.class), any());
        verify(indexGateway).createStagingIndex("10");
        verify(indexGateway).copyFromAlias(STAGING, "10");
        verify(indexGateway).markPublished(STAGING, List.of("10"));
        verify(indexGateway).switchAliasTo(STAGING);
        verify(indexGateway).verifyIds(anyString(), anyCollection());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<KnowledgeIndexDocument>> captor = ArgumentCaptor.forClass(List.class);
        verify(indexGateway).bulkIndex(anyString(), captor.capture());
        assertThat(captor.getValue()).isNotEmpty();
        assertThat(captor.getValue().get(0).chunkId()).startsWith("10#1#");
        assertThat(captor.getValue().get(0).visibility()).isEqualTo("PUBLIC");
        assertThat(captor.getValue().get(0).status()).isEqualTo("READY");
    }

    @Test
    void publishing_new_version_switches_alias_then_deletes_previous_chunks(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n新版规则：报名截止时间延长至 2027 年 1 月 20 日。\n",
                StandardCharsets.UTF_8);
        KnowledgeDocDO oldDoc = new KnowledgeDocDO();
        oldDoc.setId(10L);
        oldDoc.setTitle("报名规则");
        oldDoc.setScopeType("GLOBAL");
        oldDoc.setScopeId("0");
        oldDoc.setVersion(1);
        oldDoc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(oldDoc);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldDoc));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        KnowledgeDocDO doc = service.ingest(command);

        assertThat(doc.getVersion()).isEqualTo(2);
        assertThat(doc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        assertThat(oldDoc.getStatus()).isEqualTo(KnowledgeDocStatus.ARCHIVED.name());
        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(indexGateway);
        inOrder.verify(indexGateway).copyFromAlias(anyString(), anyString());
        inOrder.verify(indexGateway).markPublished(anyString(), anyCollection());
        inOrder.verify(indexGateway).switchAliasTo(anyString());
        inOrder.verify(indexGateway).markArchived(anyString(), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.contains("10")));
        inOrder.verify(indexGateway).deleteByDocIds(anyString(), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.contains("10")));
        inOrder.verify(indexGateway).deleteIndex("kb-old");
    }

    @Test
    void alias_switch_failure_keeps_old_chunks_and_cleans_staging(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n新版规则：报名截止时间延长至 2027 年 1 月 20 日。\n",
                StandardCharsets.UTF_8);
        KnowledgeDocDO oldDoc = new KnowledgeDocDO();
        oldDoc.setId(10L);
        oldDoc.setTitle("报名规则");
        oldDoc.setScopeType("GLOBAL");
        oldDoc.setScopeId("0");
        oldDoc.setVersion(1);
        oldDoc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(oldDoc);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldDoc));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("alias down"))
                .when(indexGateway).switchAliasTo(anyString());

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        assertThatThrownBy(() -> service.ingest(command)).isInstanceOf(BizException.class);

        // 切别名失败：旧版本与旧别名保持不变，新 staging 与 chunk 保留以便直接重试发布。
        verify(indexGateway, org.mockito.Mockito.never())
                .deleteByDocIds(anyString(), anyCollection());
        verify(indexGateway, org.mockito.Mockito.never())
                .deleteByChunkIds(anyString(), anyCollection());
        verify(indexGateway, org.mockito.Mockito.never()).deleteIndex(STAGING);
        assertThat(oldDoc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());

        // 重试发布：切别名成功后补齐 DB 状态，不再重复清理。
        org.mockito.Mockito.reset(indexGateway);
        lenient().when(indexGateway.stagingIndexName(anyString()))
                .thenAnswer(invocation -> "kb-staging-" + invocation.getArgument(0));
        when(indexGateway.currentAliasIndex()).thenReturn("kb-old");
        KnowledgeDocDO retryDoc = new KnowledgeDocDO();
        retryDoc.setId(11L);
        retryDoc.setStatus(KnowledgeDocStatus.READY.name());
        KnowledgeDocDO published = service.publish(retryDoc, List.of("10"));
        assertThat(published.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        verify(indexGateway).switchAliasTo(STAGING);
    }

    @Test
    void republish_when_alias_already_switched_is_idempotent() {
        when(indexGateway.currentAliasIndex()).thenReturn(STAGING);
        KnowledgeDocDO doc = new KnowledgeDocDO();
        doc.setId(11L);
        doc.setStatus(KnowledgeDocStatus.READY.name());

        KnowledgeDocDO published = service.publish(doc, List.of("10"));

        assertThat(published.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        verify(indexGateway, org.mockito.Mockito.never())
                .switchAliasTo(anyString());
        verify(indexGateway, org.mockito.Mockito.never())
                .copyFromAlias(anyString(), anyString());
        // 幂等重试只补齐旧版本归档，不重复切换别名；已删除的 chunk 再删一次为空操作。
        verify(indexGateway).markArchived(STAGING, List.of("10"));
    }

    @Test
    void publish_false_only_writes_staging_and_keeps_old_alias(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n报名截止时间为 2027 年 1 月 14 日 23:59。\n",
                StandardCharsets.UTF_8);
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(10L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, false
        );
        KnowledgeDocDO doc = service.ingest(command);

        assertThat(doc.getStatus()).isEqualTo(KnowledgeDocStatus.READY.name());
        verify(indexGateway, org.mockito.Mockito.never()).markPublished(anyString(), anyCollection());
        verify(indexGateway, org.mockito.Mockito.never()).switchAliasTo(anyString());
    }

    @Test
    void concurrent_publishes_are_serialized_by_publish_lock(@TempDir Path tempDir) throws Exception {
        java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger maxRunning = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(invocation -> {
            int current = running.incrementAndGet();
            maxRunning.accumulateAndGet(current, Math::max);
            Thread.sleep(120);
            running.decrementAndGet();
            return null;
        }).when(indexGateway).copyFromAlias(anyString(), anyString());
        when(indexGateway.currentAliasIndex()).thenAnswer(invocation -> STAGING + "-live");
        when(indexGateway.stagingIndexName(anyString())).thenAnswer(inv -> "kb-staging-" + inv.getArgument(0));

        KnowledgeDocDO first = new KnowledgeDocDO();
        first.setId(21L);
        first.setStatus(KnowledgeDocStatus.READY.name());
        KnowledgeDocDO second = new KnowledgeDocDO();
        second.setId(22L);
        second.setStatus(KnowledgeDocStatus.READY.name());

        Thread t1 = new Thread(() -> service.publish(first, List.of()));
        Thread t2 = new Thread(() -> service.publish(second, List.of()));
        t1.start();
        t2.start();
        t1.join();
        t2.join();

        // 发布锁保证“复制 live 快照 + 切别名”不会并发执行，避免互相覆盖。
        assertThat(maxRunning.get()).isEqualTo(1);
    }

    @Test
    void delete_old_chunks_failure_keeps_new_chunks(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n新版规则：报名截止时间延长至 2027 年 1 月 20 日。\n",
                StandardCharsets.UTF_8);
        KnowledgeDocDO oldDoc = new KnowledgeDocDO();
        oldDoc.setId(10L);
        oldDoc.setTitle("报名规则");
        oldDoc.setScopeType("GLOBAL");
        oldDoc.setScopeId("0");
        oldDoc.setVersion(1);
        oldDoc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(oldDoc);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldDoc));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("delete old failed"))
                .when(indexGateway).deleteByDocIds(anyString(), anyCollection());

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        KnowledgeDocDO doc = service.ingest(command);

        // 旧 chunk 删除失败已归档、不再混用；新版本继续可用，失败记录 error 供补偿。
        assertThat(doc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        verify(indexGateway).markArchived(anyString(), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.contains("10")));
        verify(indexGateway, org.mockito.Mockito.never())
                .deleteByChunkIds(anyString(), anyCollection());
    }

    @Test
    void delete_previous_index_failure_keeps_new_version_published(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n新版规则：报名截止时间延长至 2027 年 1 月 20 日。\n",
                StandardCharsets.UTF_8);
        KnowledgeDocDO oldDoc = new KnowledgeDocDO();
        oldDoc.setId(10L);
        oldDoc.setTitle("报名规则");
        oldDoc.setScopeType("GLOBAL");
        oldDoc.setScopeId("0");
        oldDoc.setVersion(1);
        oldDoc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(oldDoc);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldDoc));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("index delete failed"))
                .when(indexGateway).deleteIndex("kb-old");

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        KnowledgeDocDO doc = service.ingest(command);

        // 旧索引删除失败只留下 orphan 索引，按 error 日志人工补偿；新版本保持可用。
        assertThat(doc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        verify(indexGateway).switchAliasTo(STAGING);
        verify(indexGateway).deleteIndex("kb-old");
    }

    @Test
    void archive_failure_rolls_back_alias_and_keeps_old_version_published(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n新版规则：报名截止时间延长至 2027 年 1 月 20 日。\n",
                StandardCharsets.UTF_8);
        KnowledgeDocDO oldDoc = new KnowledgeDocDO();
        oldDoc.setId(10L);
        oldDoc.setTitle("报名规则");
        oldDoc.setScopeType("GLOBAL");
        oldDoc.setScopeId("0");
        oldDoc.setVersion(1);
        oldDoc.setStatus(KnowledgeDocStatus.PUBLISHED.name());
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(oldDoc);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(oldDoc));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of(), Set.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("archive failed"))
                .when(indexGateway).markArchived(anyString(), anyCollection());

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        assertThatThrownBy(() -> service.ingest(command)).isInstanceOf(BizException.class);

        // 归档失败会把别名回滚到旧索引，旧版本仍可检索，且不会与新版本混用。
        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(indexGateway);
        inOrder.verify(indexGateway).switchAliasTo(STAGING);
        inOrder.verify(indexGateway).switchAliasTo("kb-old");
        assertThat(oldDoc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
    }

    @Test
    void new_version_in_staging_keeps_old_version_searchable_and_invisible_before_publish(
            @TempDir Path tempDir) throws Exception {
        InMemoryIndexGateway gateway = new InMemoryIndexGateway();
        KnowledgeIngestService ingestService = serviceWith(gateway);
        stubEmbeddingAndInsert(10L);

        Path v1 = tempDir.resolve("rules-v1.md");
        Files.writeString(v1, "# 报名规则\n报名截止时间为 2027 年 1 月 14 日 23:59。\n", StandardCharsets.UTF_8);
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        KnowledgeDocDO first = ingestService.ingest(new KnowledgeIngestCommand(
                v1, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        ));
        assertThat(first.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        assertThat(gateway.searchableContents()).anyMatch(text -> text.contains("1 月 14 日"));

        // v2 只写 staging 不发布：staging 期间旧版本仍可检索，新版本不可检索。
        Path v2 = tempDir.resolve("rules-v2.md");
        Files.writeString(v2, "# 报名规则\n报名截止时间为 2027 年 1 月 20 日 23:59。\n", StandardCharsets.UTF_8);
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null).thenReturn(first);
        when(docMapper.selectList(any(Wrapper.class))).thenReturn(List.of(first));
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(11L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        KnowledgeDocDO second = ingestService.ingest(new KnowledgeIngestCommand(
                v2, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, false
        ));
        assertThat(second.getStatus()).isEqualTo(KnowledgeDocStatus.READY.name());
        assertThat(gateway.searchableContents()).anyMatch(text -> text.contains("1 月 14 日"));
        assertThat(gateway.searchableContents()).noneMatch(text -> text.contains("1 月 20 日"));

        // 显式重试发布后才切换别名，旧版本 chunk 被归档删除。
        ingestService.publish(second, List.of("10"));
        assertThat(gateway.searchableContents()).noneMatch(text -> text.contains("1 月 14 日"));
        assertThat(gateway.searchableContents()).anyMatch(text -> text.contains("1 月 20 日"));
        assertThat(gateway.searchableDocIds()).containsExactly("11");
    }

    @Test
    void concurrent_publishes_of_different_documents_both_survive_alias_switch() {
        InMemoryIndexGateway gateway = new InMemoryIndexGateway();
        KnowledgeIngestService ingestService = serviceWith(gateway);
        gateway.putDocument("index-base", indexDoc("0#1#1", "0", "旧规则"), "PUBLISHED");
        gateway.putDocument("staging-21", indexDoc("21#1#1", "21", "文档 21"), "READY");
        gateway.putDocument("staging-22", indexDoc("22#1#1", "22", "文档 22"), "READY");
        gateway.setAlias("index-base");

        KnowledgeDocDO first = readyDoc(21L);
        KnowledgeDocDO second = readyDoc(22L);
        Thread t1 = new Thread(() -> ingestService.publish(first, List.of()));
        Thread t2 = new Thread(() -> ingestService.publish(second, List.of()));
        t1.start();
        t2.start();
        join(t1, t2);

        // 两个不同文档并发发布后，后发布者复制的是先发布者切换后的 live 快照，互不覆盖。
        assertThat(gateway.searchableDocIds()).containsExactlyInAnyOrder("0", "21", "22");
        assertThat(first.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        assertThat(second.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
    }

    private KnowledgeIngestService serviceWith(KnowledgeIndexGateway gateway) {
        return new KnowledgeIngestService(
                properties,
                new KnowledgeChunker(),
                embeddingClient,
                gateway,
                docMapper,
                chunkMapper,
                editionMapper,
                storageService,
                Clock.fixed(Instant.parse("2026-12-16T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        );
    }

    private void stubEmbeddingAndInsert(long docId) {
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(docId);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(text -> new float[]{0.1f, 0.2f}).toList();
        });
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
                List.of(0.1f), "GLOBAL", null, null, null, null, null,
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

    /** 内存版索引网关：模拟别名、staging、复制、归档与删除，用于发布一致性集成测试。 */
    private static final class InMemoryIndexGateway implements KnowledgeIndexGateway {

        private final Map<String, Map<String, Entry>> indices = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<String, String> stagingByDoc = new java.util.concurrent.ConcurrentHashMap<>();
        private volatile String alias;

        private record Entry(KnowledgeIndexDocument document, String status) {
        }

        void putDocument(String index, KnowledgeIndexDocument document, String status) {
            indices.computeIfAbsent(index, key -> new java.util.concurrent.ConcurrentHashMap<>())
                    .put(document.chunkId(), new Entry(document, status));
        }

        void setAlias(String index) {
            alias = index;
        }

        List<String> searchableDocIds() {
            return searchable().stream().map(Entry::document).map(KnowledgeIndexDocument::docId).toList();
        }

        List<String> searchableContents() {
            return searchable().stream().map(Entry::document).map(KnowledgeIndexDocument::content).toList();
        }

        private List<Entry> searchable() {
            if (alias == null) {
                return List.of();
            }
            return indices.getOrDefault(alias, Map.of()).values().stream()
                    .filter(entry -> "PUBLISHED".equals(entry.status()))
                    .toList();
        }

        @Override
        public String createStagingIndex(String docKey) {
            String name = "staging-" + docKey;
            indices.put(name, new java.util.concurrent.ConcurrentHashMap<>());
            stagingByDoc.put(docKey, name);
            return name;
        }

        @Override
        public String stagingIndexName(String docKey) {
            return stagingByDoc.getOrDefault(docKey, "staging-" + docKey);
        }

        @Override
        public void copyFromAlias(String stagingIndex, String excludeDocId) {
            Map<String, Entry> target = indices.computeIfAbsent(
                    stagingIndex, key -> new java.util.concurrent.ConcurrentHashMap<>());
            if (alias == null) {
                return;
            }
            indices.getOrDefault(alias, Map.of()).forEach((chunkId, entry) -> {
                if (!entry.document().docId().equals(excludeDocId)) {
                    target.put(chunkId, entry);
                }
            });
        }

        @Override
        public BulkIndexResult bulkIndex(String index, List<KnowledgeIndexDocument> documents) {
            Map<String, Entry> target = indices.computeIfAbsent(
                    index, key -> new java.util.concurrent.ConcurrentHashMap<>());
            documents.forEach(document -> target.put(
                    document.chunkId(), new Entry(document, document.status())));
            return new BulkIndexResult(true, documents.size(), List.of());
        }

        @Override
        public IndexVerifyResult verifyIds(String index, Collection<String> expectedIds) {
            Set<String> present = indices.getOrDefault(index, Map.of()).keySet();
            Set<String> missing = expectedIds.stream()
                    .filter(id -> !present.contains(id))
                    .collect(java.util.stream.Collectors.toSet());
            return new IndexVerifyResult(missing, Set.of());
        }

        @Override
        public void deleteByDocIds(String index, Collection<String> docIds) {
            Map<String, Entry> target = indices.get(index);
            if (target != null) {
                target.entrySet().removeIf(entry -> docIds.contains(entry.getValue().document().docId()));
            }
        }

        @Override
        public void deleteByChunkIds(String index, Collection<String> chunkIds) {
            Map<String, Entry> target = indices.get(index);
            if (target != null) {
                chunkIds.forEach(target::remove);
            }
        }

        @Override
        public void markPublished(String index, Collection<String> docIds) {
            updateStatus(index, docIds, "PUBLISHED");
        }

        @Override
        public void markArchived(String index, Collection<String> docIds) {
            updateStatus(index, docIds, "ARCHIVED");
        }

        private void updateStatus(String index, Collection<String> docIds, String status) {
            Map<String, Entry> target = indices.get(index);
            if (target != null) {
                target.replaceAll((chunkId, entry) -> docIds.contains(entry.document().docId())
                        ? new Entry(entry.document(), status)
                        : entry);
            }
        }

        @Override
        public void switchAliasTo(String index) {
            alias = index;
        }

        @Override
        public String currentAliasIndex() {
            return alias;
        }

        @Override
        public void deleteIndex(String index) {
            indices.remove(index);
        }

        @Override
        public KnowledgeSearchResult search(KnowledgeSearchQuery query) {
            throw new UnsupportedOperationException("search not used in ingest tests");
        }

        @Override
        public boolean available() {
            return true;
        }
    }

    @Test
    void retry_ingest_of_ready_document_republishes_without_rewriting_chunks(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n报名截止时间为 2027 年 1 月 14 日 23:59。\n", StandardCharsets.UTF_8);
        KnowledgeDocDO ready = new KnowledgeDocDO();
        ready.setId(11L);
        ready.setTitle("报名规则");
        ready.setScopeType("GLOBAL");
        ready.setScopeId("0");
        ready.setVersion(1);
        ready.setStatus(KnowledgeDocStatus.READY.name());
        // 同内容重复入库：命中已有 READY 文档，直接重试发布而不是重写切片。
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(ready);

        KnowledgeDocDO published = service.ingest(new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        ));

        assertThat(published.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
        verify(chunkMapper, org.mockito.Mockito.never()).insert(any(KnowledgeChunkDO.class));
        verify(indexGateway).copyFromAlias(STAGING, "11");
        verify(indexGateway).switchAliasTo(STAGING);
    }

    @Test
    void failed_verify_cleans_up_written_chunks_and_staging(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.md");
        Files.writeString(file, "# 报名规则\n报名截止时间为 2027 年 1 月 14 日 23:59。\n",
                StandardCharsets.UTF_8);
        when(docMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        doAnswer(invocation -> {
            KnowledgeDocDO doc = invocation.getArgument(0);
            doc.setId(10L);
            return 1;
        }).when(docMapper).insert(any(KnowledgeDocDO.class));
        when(chunkMapper.insert(any(KnowledgeChunkDO.class))).thenReturn(1);
        when(embeddingClient.embed(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        when(indexGateway.bulkIndex(anyString(), anyList()))
                .thenReturn(new BulkIndexResult(true, 1, List.of()));
        when(indexGateway.verifyIds(anyString(), anyCollection()))
                .thenReturn(new IndexVerifyResult(Set.of("10#1#1"), Set.of()));

        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "报名规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        assertThatThrownBy(() -> service.ingest(command)).isInstanceOf(BizException.class);
        verify(indexGateway).deleteByChunkIds(anyString(), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.contains("10#1#1")));
        verify(indexGateway).deleteIndex(STAGING);
    }

    @Test
    void rejects_pdf_in_v1(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rules.pdf");
        Files.writeString(file, "pdf", StandardCharsets.UTF_8);
        KnowledgeIngestCommand command = new KnowledgeIngestCommand(
                file, "规则", "GLOBAL", "0", null, null, null, null,
                1L, null, null, true
        );
        assertThatThrownBy(() -> service.ingest(command))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("MD/TXT");
    }
}

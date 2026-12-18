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
import java.util.List;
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
        inOrder.verify(indexGateway).markPublished(anyString(), anyCollection());
        inOrder.verify(indexGateway).switchAliasTo(anyString());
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

        // 切别名失败发生在删除旧 chunk 之前：旧版本完好保留，仅清理本次写入的新 chunk 与 staging。
        verify(indexGateway, org.mockito.Mockito.never())
                .deleteByDocIds(anyString(), anyCollection());
        verify(indexGateway).deleteByChunkIds(anyString(), org.mockito.ArgumentMatchers.argThat(
                ids -> ids.stream().anyMatch(id -> id.startsWith("11#2#"))));
        verify(indexGateway).deleteIndex(STAGING);
        assertThat(oldDoc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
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
        assertThatThrownBy(() -> service.ingest(command)).isInstanceOf(BizException.class);

        // 已进入删除旧 chunk 的破坏性阶段：失败时不能清理新 chunk，避免新旧版本都不存在。
        verify(indexGateway, org.mockito.Mockito.never())
                .deleteByChunkIds(anyString(), anyCollection());
        assertThat(oldDoc.getStatus()).isEqualTo(KnowledgeDocStatus.PUBLISHED.name());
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

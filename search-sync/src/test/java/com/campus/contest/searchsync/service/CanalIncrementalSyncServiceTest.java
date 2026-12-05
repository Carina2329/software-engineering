package com.campus.contest.searchsync.service;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.campus.contest.searchsync.canal.CanalBatch;
import com.campus.contest.searchsync.canal.CanalEventReader;
import com.campus.contest.searchsync.canal.CanalMutation;
import com.campus.contest.searchsync.elasticsearch.MutableSearchIndexClient;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.state.BinlogPosition;
import com.campus.contest.searchsync.state.SyncCheckpoint;
import com.campus.contest.searchsync.state.SyncStateStore;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CanalIncrementalSyncServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T05:00:03Z");

    @Test
    void writesElasticsearchThenCheckpointThenAcknowledges() {
        Fixture fixture = fixture(2);
        when(fixture.planner.plan(fixture.mutation))
                .thenReturn(List.of(DocumentChange.upsert(document())));
        fixture.service.initializeNew(new BinlogPosition("mysql-bin.000123", 4560));
        reset(fixture.stateStore);

        fixture.service.process(fixture.batch);

        InOrder order = inOrder(fixture.client, fixture.stateStore, fixture.reader);
        order.verify(fixture.client).upsertDocument("target-index", document());
        order.verify(fixture.stateStore).save(any(SyncCheckpoint.class));
        order.verify(fixture.reader).acknowledge(17L);
        SyncCheckpoint checkpoint = fixture.service.checkpoint();
        assertThat(checkpoint.position()).isEqualTo(new BinlogPosition("mysql-bin.000123", 4567));
        assertThat(checkpoint.successCount()).isEqualTo(1);
        assertThat(checkpoint.retryCount()).isZero();
    }

    @Test
    void retriesFiniteFailuresWithoutAcknowledgingEarly() {
        Fixture fixture = fixture(2);
        when(fixture.planner.plan(fixture.mutation))
                .thenReturn(List.of(DocumentChange.upsert(document())));
        doThrow(new IllegalStateException("ES unavailable"))
                .doThrow(new IllegalStateException("ES still unavailable"))
                .doNothing()
                .when(fixture.client)
                .upsertDocument(anyString(), any(ContestSearchDocument.class));
        fixture.service.initializeNew(new BinlogPosition("mysql-bin.000123", 4560));

        fixture.service.process(fixture.batch);

        verify(fixture.client, times(3))
                .upsertDocument(anyString(), any(ContestSearchDocument.class));
        verify(fixture.reader).acknowledge(17L);
        assertThat(fixture.service.checkpoint().retryCount()).isEqualTo(2);
        assertThat(fixture.service.checkpoint().successCount()).isEqualTo(1);
    }

    @Test
    void processingSameBatchTwiceRemainsIdempotentById() {
        Fixture fixture = fixture(0);
        when(fixture.planner.plan(fixture.mutation))
                .thenReturn(List.of(DocumentChange.upsert(document())));
        fixture.service.initializeNew(new BinlogPosition("mysql-bin.000123", 4560));

        fixture.service.process(fixture.batch);
        fixture.service.process(fixture.batch);

        verify(fixture.client, times(2))
                .upsertDocument("target-index", document());
        assertThat(fixture.service.checkpoint().position())
                .isEqualTo(new BinlogPosition("mysql-bin.000123", 4567));
        assertThat(fixture.service.checkpoint().successCount()).isEqualTo(2);
    }

    @Test
    void exhaustedRetriesRollBackBatchAndDoNotAdvanceCheckpoint() {
        Fixture fixture = fixture(1);
        when(fixture.planner.plan(fixture.mutation))
                .thenReturn(List.of(DocumentChange.upsert(document())));
        doThrow(new IllegalStateException("ES unavailable"))
                .when(fixture.client)
                .upsertDocument(anyString(), any(ContestSearchDocument.class));
        BinlogPosition start = new BinlogPosition("mysql-bin.000123", 4560);
        fixture.service.initializeNew(start);

        assertThatThrownBy(() -> fixture.service.process(fixture.batch))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("failed after 2 attempts");

        verify(fixture.reader, never()).acknowledge(17L);
        verify(fixture.reader).rollback(17L);
        assertThat(fixture.service.checkpoint().position()).isEqualTo(start);
        assertThat(fixture.service.checkpoint().failureCount()).isEqualTo(1);
    }

    private Fixture fixture(int maxRetries) {
        CanalEventReader reader = mock(CanalEventReader.class);
        when(reader.isConnected()).thenReturn(true);
        CanalDocumentPlanner planner = mock(CanalDocumentPlanner.class);
        MutableSearchIndexClient client = mock(MutableSearchIndexClient.class);
        SyncStateStore stateStore = mock(SyncStateStore.class);
        CanalMutation mutation = new CanalMutation(
                "contest_db",
                "contest_edition",
                CanalEntry.EventType.UPDATE,
                Map.of(),
                Map.of("id", "2001"),
                "mysql-bin.000123",
                4567,
                NOW.minusSeconds(1),
                "mysql-bin.000123:4567:contest_edition:UPDATE:2001"
        );
        CanalBatch batch = new CanalBatch(17L, List.of(mutation), 1);
        CanalIncrementalSyncService service = new CanalIncrementalSyncService(
                "example",
                "target-index",
                "target-alias",
                Duration.ofSeconds(1),
                maxRetries,
                Duration.ofMillis(10),
                reader,
                planner,
                client,
                stateStore,
                Clock.fixed(NOW, ZoneOffset.UTC),
                duration -> {
                }
        );
        return new Fixture(reader, planner, client, stateStore, mutation, batch, service);
    }

    private ContestSearchDocument document() {
        return new ContestSearchDocument(
                "2001",
                "1001",
                "全国大学生数学建模竞赛",
                "CUMCM",
                "MATH_MODELING",
                "数学建模类",
                "NATIONAL",
                "中国工业与应用数学学会",
                "数学建模实践竞赛",
                "2026 年数学建模竞赛",
                2026,
                "REGISTERING",
                "PUBLIC",
                "5001",
                null,
                null,
                OffsetDateTime.parse("2026-09-10T23:59:59+08:00"),
                OffsetDateTime.parse("2026-09-20T23:59:59+08:00"),
                OffsetDateTime.parse("2026-12-05T10:00:00+08:00"),
                ContestSearchDocument.suggest(
                        "全国大学生数学建模竞赛",
                        "2026 年数学建模竞赛"
                )
        );
    }

    private record Fixture(
            CanalEventReader reader,
            CanalDocumentPlanner planner,
            MutableSearchIndexClient client,
            SyncStateStore stateStore,
            CanalMutation mutation,
            CanalBatch batch,
            CanalIncrementalSyncService service
    ) {
    }
}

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

/**
 * 验证 Canal 增量同步的核心顺序、重试和失败语义。
 *
 * <p>这是整个同步链路最关键的测试类，明确验证四件事：ES 写入成功 → checkpoint
 * 持久化 → Canal ACK；有限失败自动重试；同一批重放保持幂等；重试耗尽时 rollback
 * 且 checkpoint 不前进。</p>
 */
class CanalIncrementalSyncServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T05:00:03Z");

    /** 成功路径：必须先写 ES，再保存 checkpoint，最后 ACK；成功后位点推进到 4567。 */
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

    /** 前两次 ES 失败、第三次成功时，应重试 3 次后才 ACK，retryCount=2、successCount=1。 */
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

    /** 同一批事件重复处理两次，两次都用相同目标文档覆盖，不改变最终位点语义。 */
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

    /** 重试次数耗尽时必须抛异常、rollback 整批、不 ACK，checkpoint 留在起始位点且计失败一次。 */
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

    /** 创建包含 mock reader/planner/client/stateStore 和固定时钟/空睡眠的测试夹具。 */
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

    /** 构造一份测试用完整届次文档，_id 为 editionId=2001。 */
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

    /** 汇总测试所需的所有协作对象，避免每个测试重复声明参数。 */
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

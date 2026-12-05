package com.campus.contest.searchsync.canal;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.campus.contest.searchsync.config.CanalSettings;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CanalConnectorEventReaderTest {

    @Test
    void mapsRowChangeAndColumnsWithoutUsingBinlogRowAsDocument() {
        CanalConnector connector = mock(CanalConnector.class);
        CanalSettings settings = settings();
        CanalConnectorEventReader reader = new CanalConnectorEventReader(
                settings,
                () -> connector
        );
        Instant executeTime = Instant.parse("2026-12-05T05:00:00Z");
        Message message = new Message(17L, List.of(entry(executeTime)));
        when(connector.getWithoutAck(eq(100), eq(5000L), eq(TimeUnit.MILLISECONDS)))
                .thenReturn(message);
        when(connector.checkValid()).thenReturn(true);

        reader.connect();
        CanalBatch batch = reader.getWithoutAck(Duration.ofSeconds(5)).orElseThrow();

        assertThat(batch.batchId()).isEqualTo(17L);
        assertThat(batch.mutations()).hasSize(1);
        CanalMutation mutation = batch.mutations().get(0);
        assertThat(mutation.tableName()).isEqualTo("contest_edition");
        assertThat(mutation.eventType()).isEqualTo(CanalEntry.EventType.UPDATE);
        assertThat(mutation.value("id")).isEqualTo("2001");
        assertThat(mutation.value("edition_name")).isEqualTo("2026 年数学建模竞赛");
        assertThat(mutation.before().get("edition_name")).isEqualTo("旧届次名称");
        assertThat(mutation.binlogFile()).isEqualTo("mysql-bin.000123");
        assertThat(mutation.binlogPosition()).isEqualTo(4567);
        assertThat(mutation.executeTime()).isEqualTo(executeTime);
        assertThat(mutation.eventId()).contains("contest_edition:UPDATE:2001");
        assertThat(reader.isConnected()).isTrue();

        verify(connector).connect();
        verify(connector).subscribe(settings.filterRegex());
    }

    private CanalSettings settings() {
        return new CanalSettings(
                "127.0.0.1",
                11111,
                "example",
                null,
                "",
                "contest_db\\.(contest|contest_edition|sys_dict_type|sys_dict_item)",
                100,
                Duration.ofSeconds(5),
                3,
                Duration.ofMillis(10),
                Path.of("target/test-sync-state.json"),
                0
        );
    }

    private CanalEntry.Entry entry(Instant executeTime) {
        CanalEntry.Column beforeName = CanalEntry.Column.newBuilder()
                .setName("edition_name")
                .setValue("旧届次名称")
                .setIsNull(false)
                .build();
        CanalEntry.Column afterId = CanalEntry.Column.newBuilder()
                .setName("id")
                .setValue("2001")
                .setIsNull(false)
                .build();
        CanalEntry.Column afterName = CanalEntry.Column.newBuilder()
                .setName("edition_name")
                .setValue("2026 年数学建模竞赛")
                .setIsNull(false)
                .build();
        CanalEntry.RowData rowData = CanalEntry.RowData.newBuilder()
                .addBeforeColumns(beforeName)
                .addAfterColumns(afterId)
                .addAfterColumns(afterName)
                .build();
        CanalEntry.RowChange rowChange = CanalEntry.RowChange.newBuilder()
                .setEventType(CanalEntry.EventType.UPDATE)
                .setIsDdl(false)
                .addRowDatas(rowData)
                .build();
        CanalEntry.Header header = CanalEntry.Header.newBuilder()
                .setLogfileName("mysql-bin.000123")
                .setLogfileOffset(4567)
                .setExecuteTime(executeTime.toEpochMilli())
                .setSchemaName("contest_db")
                .setTableName("contest_edition")
                .setEventType(CanalEntry.EventType.UPDATE)
                .build();
        return CanalEntry.Entry.newBuilder()
                .setHeader(header)
                .setEntryType(CanalEntry.EntryType.ROWDATA)
                .setStoreValue(rowChange.toByteString())
                .build();
    }
}

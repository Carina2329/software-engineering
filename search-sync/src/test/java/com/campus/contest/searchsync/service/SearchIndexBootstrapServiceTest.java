package com.campus.contest.searchsync.service;

import com.campus.contest.searchsync.db.ContestSearchSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.elasticsearch.SearchIndexClient;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.model.ContestSearchRow;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证全量重建服务的安全顺序。
 *
 * <p>全量导入的底线：只有 MySQL 和 ES 数量一致时才切 alias；任何失败都不能影响旧查询入口，
 * 并尽量清理暂存索引。</p>
 */
class SearchIndexBootstrapServiceTest {

    /** 正常路径验证：建索引、bulk 写入、计数一致、切别名、最后删除旧索引。 */
    @Test
    void switchesAliasOnlyAfterCountsMatch() {
        ContestSearchSource source = mock(ContestSearchSource.class);
        SearchIndexClient client = mock(SearchIndexClient.class);
        List<ContestSearchRow> rows = List.of(row(1L), row(2L));
        when(client.ping()).thenReturn(true);
        when(source.count()).thenReturn(2L, 2L);
        when(client.resolveAlias("contest_search_live")).thenReturn(List.of("old_index"));
        when(source.fetchAfter(0L, 500)).thenReturn(rows);
        when(source.fetchAfter(2L, 500)).thenReturn(List.of());
        when(client.count(anyString())).thenReturn(2L);

        BootstrapResult result = service(source, client).rebuild();

        assertThat(result.physicalIndex())
                .isEqualTo("contest_search_v1_20261204120000999_abcdef12");
        assertThat(result.mysqlDocumentCount()).isEqualTo(2);
        assertThat(result.elasticsearchDocumentCount()).isEqualTo(2);
        verify(client).createIndex(eq(result.physicalIndex()), anyString());
        verify(client).bulkIndex(eq(result.physicalIndex()), anyList());
        verify(client).switchAlias(
                "contest_search_live",
                result.physicalIndex(),
                List.of("old_index")
        );
        verify(client).deleteIndex("old_index");
    }

    /** 数量不一致时抛异常，不切 alias，并删除本次失败的暂存索引。 */
    @Test
    void countMismatchDoesNotSwitchAliasAndDeletesStagingIndex() {
        ContestSearchSource source = mock(ContestSearchSource.class);
        SearchIndexClient client = mock(SearchIndexClient.class);
        when(client.ping()).thenReturn(true);
        when(source.count()).thenReturn(2L);
        when(client.resolveAlias("contest_search_live")).thenReturn(List.of());
        when(source.fetchAfter(0L, 500)).thenReturn(List.of(row(1L), row(2L)));
        when(source.fetchAfter(2L, 500)).thenReturn(List.of());
        when(client.count(anyString())).thenReturn(1L);
        when(client.indexExists(anyString())).thenReturn(true);

        assertThatThrownBy(() -> service(source, client).rebuild())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("count mismatch");

        verify(client, never()).switchAlias(anyString(), anyString(), anyList());
        verify(client).deleteIndex("contest_search_v1_20261204120000999_abcdef12");
    }

    /** 用固定 UTC 时钟和固定随机后缀创建可预测的 BootstrapService 测试实例。 */
    private SearchIndexBootstrapService service(
            ContestSearchSource source,
            SearchIndexClient client
    ) {
        return new SearchIndexBootstrapService(
                source,
                client,
                new ContestDocumentMapper(),
                Clock.fixed(
                        Instant.parse("2026-12-04T12:00:00.999Z"),
                        ZoneOffset.UTC
                ),
                () -> "abcdef12",
                "contest_search_live",
                500,
                false
        );
    }

    /** 构造一个用于全量分页的完整届次行。 */
    private ContestSearchRow row(long editionId) {
        return new ContestSearchRow(
                editionId,
                100L + editionId,
                "全国大学生数学建模竞赛",
                "CUMCM",
                "MATH_MODELING",
                "数学建模类",
                "NATIONAL",
                "中国工业与应用数学学会",
                "数学建模实践竞赛",
                "2026 年竞赛",
                2026,
                1,
                "PUBLIC",
                5001L,
                null,
                null,
                LocalDateTime.of(2026, 9, 10, 23, 59),
                LocalDateTime.of(2026, 9, 20, 23, 59),
                LocalDateTime.of(2026, 12, 3, 10, 0)
        );
    }
}

package com.campus.contest.searchsync.service;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.campus.contest.searchsync.canal.CanalMutation;
import com.campus.contest.searchsync.db.IncrementalContestSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.model.ContestSearchRow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 CanalDocumentPlanner 的“表变化 → 需要 upsert/delete 哪些届次文档”的规则。
 *
 * <p>规划器只回查 MySQL 并生成动作，不写 ES；它必须正确处理竞赛主档、届次和分类字典
 * 三类事件，以及重复行去重和失效文档删除。</p>
 */
class CanalDocumentPlannerTest {

    /**
     * contest 主档变化时，该竞赛下所有有效届次都要 upsert；
     * 历史 ID 里不在有效列表中的旧届次要 delete。
     */
    @Test
    void contestChangeRebuildsAllActiveEditionsAndDeletesStaleIds() {
        IncrementalContestSource source = mock(IncrementalContestSource.class);
        when(source.findEditionsByContest(1001L))
                .thenReturn(List.of(row(2001L, 1001L), row(2002L, 1001L)));
        when(source.findEditionIdsByContestIncludingDeleted(1001L))
                .thenReturn(List.of(2001L, 2002L, 2003L));
        CanalDocumentPlanner planner = new CanalDocumentPlanner(
                source,
                new ContestDocumentMapper()
        );

        List<DocumentChange> changes = planner.plan(mutation(
                "contest",
                "UPDATE",
                Map.of("id", "1001")
        ));

        assertThat(changes).extracting(DocumentChange::editionId)
                .containsExactly("2001", "2002", "2003");
        assertThat(changes).filteredOn(DocumentChange::isDelete)
                .extracting(DocumentChange::editionId)
                .containsExactly("2003");
    }

    /** contest_edition 删除事件回查不到有效行时，应生成按 edition_id 删除的 DocumentChange。 */
    @Test
    void editionDeleteAlwaysDeletesById() {
        IncrementalContestSource source = mock(IncrementalContestSource.class);
        when(source.findEdition(2001L)).thenReturn(Optional.empty());
        CanalDocumentPlanner planner = new CanalDocumentPlanner(
                source,
                new ContestDocumentMapper()
        );

        List<DocumentChange> changes = planner.plan(mutation(
                "contest_edition",
                "DELETE",
                Map.of("id", "2001")
        ));

        assertThat(changes).containsExactly(DocumentChange.delete("2001"));
    }

    /** 分类字典变化要重建所有有效届次；重复返回的 edition_id 只保留一条 upsert。 */
    @Test
    void categoryDictionaryChangeRebuildsEveryActiveDocument() {
        IncrementalContestSource source = mock(IncrementalContestSource.class);
        when(source.findAllActiveEditions()).thenReturn(List.of(
                row(2002L, 1001L),
                row(2001L, 1001L),
                row(2001L, 1001L)
        ));
        CanalDocumentPlanner planner = new CanalDocumentPlanner(
                source,
                new ContestDocumentMapper()
        );

        List<DocumentChange> changes = planner.plan(mutation(
                "sys_dict_item",
                "UPDATE",
                Map.of("id", "3001")
        ));

        assertThat(changes).extracting(DocumentChange::editionId)
                .containsExactly("2001", "2002");
        assertThat(changes).noneMatch(DocumentChange::isDelete);
    }

    /** 构造一条只带表名、事件类型和 after 的测试 CanalMutation。 */
    private CanalMutation mutation(
            String table,
            String eventType,
            Map<String, String> after
    ) {
        return new CanalMutation(
                "contest_db",
                table,
                CanalEntry.EventType.valueOf(eventType),
                Map.of(),
                after,
                "mysql-bin.000123",
                4567,
                Instant.parse("2026-12-05T05:00:00Z"),
                "event-" + table
        );
    }

    /** 构造一份最小但完整的有效竞赛届次行，供规划器测试映射。 */
    private ContestSearchRow row(long editionId, long contestId) {
        return new ContestSearchRow(
                editionId,
                contestId,
                "全国大学生数学建模竞赛",
                "CUMCM",
                "MATH_MODELING",
                "数学建模类",
                "NATIONAL",
                "中国工业与应用数学学会",
                "数学建模实践竞赛",
                "2026 年数学建模竞赛",
                2026,
                1,
                "PUBLIC",
                5001L,
                null,
                null,
                LocalDateTime.of(2026, 9, 10, 23, 59),
                LocalDateTime.of(2026, 9, 20, 23, 59),
                LocalDateTime.of(2026, 12, 5, 10, 0)
        );
    }
}

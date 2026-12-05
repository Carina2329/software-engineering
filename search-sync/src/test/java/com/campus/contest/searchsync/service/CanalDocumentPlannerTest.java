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

class CanalDocumentPlannerTest {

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

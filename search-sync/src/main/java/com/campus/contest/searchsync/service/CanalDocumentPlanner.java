package com.campus.contest.searchsync.service;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.campus.contest.searchsync.canal.CanalMutation;
import com.campus.contest.searchsync.db.IncrementalContestSource;
import com.campus.contest.searchsync.document.ContestDocumentMapper;
import com.campus.contest.searchsync.model.ContestSearchRow;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CanalDocumentPlanner {

    private final IncrementalContestSource source;
    private final ContestDocumentMapper mapper;

    public CanalDocumentPlanner(
            IncrementalContestSource source,
            ContestDocumentMapper mapper
    ) {
        this.source = source;
        this.mapper = mapper;
    }

    public List<DocumentChange> plan(CanalMutation mutation) {
        if (!isRowChange(mutation.eventType())) {
            return List.of();
        }
        return switch (mutation.tableName()) {
            case "contest" -> planContest(mutation.longValue("id"));
            case "contest_edition" -> planEdition(mutation.longValue("id"));
            case "sys_dict_type", "sys_dict_item" -> planCategoryDictionary();
            default -> List.of();
        };
    }

    private List<DocumentChange> planContest(long contestId) {
        List<ContestSearchRow> rows = source.findEditionsByContest(contestId);
        List<Long> historicalIds = source.findEditionIdsByContestIncludingDeleted(contestId);
        Set<Long> activeIds = new HashSet<>();
        List<DocumentChange> changes = new ArrayList<>(rows.size());
        for (ContestSearchRow row : rows) {
            activeIds.add(row.editionId());
            changes.add(DocumentChange.upsert(mapper.map(row)));
        }
        for (Long historicalId : historicalIds) {
            if (!activeIds.contains(historicalId)) {
                changes.add(DocumentChange.delete(Long.toString(historicalId)));
            }
        }
        return List.copyOf(changes);
    }

    private List<DocumentChange> planEdition(long editionId) {
        return source.findEdition(editionId)
                .map(row -> List.of(DocumentChange.upsert(mapper.map(row))))
                .orElseGet(() -> List.of(DocumentChange.delete(Long.toString(editionId))));
    }

    private List<DocumentChange> planCategoryDictionary() {
        List<ContestSearchRow> rows = source.findAllActiveEditions();
        Map<Long, ContestSearchRow> uniqueRows = new HashMap<>();
        for (ContestSearchRow row : rows) {
            uniqueRows.put(row.editionId(), row);
        }
        return uniqueRows.values().stream()
                .sorted((left, right) -> Long.compare(left.editionId(), right.editionId()))
                .map(mapper::map)
                .map(DocumentChange::upsert)
                .toList();
    }

    private boolean isRowChange(CanalEntry.EventType eventType) {
        return eventType == CanalEntry.EventType.INSERT
                || eventType == CanalEntry.EventType.UPDATE
                || eventType == CanalEntry.EventType.DELETE;
    }
}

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

/**
 * 把“某张表发生了变化”翻译成“需要 upsert/delete 哪些 edition 文档”。
 *
 * <p>规划器只读取 MySQL，不写 ES。真正的写入顺序、重试和 checkpoint 由
 * CanalIncrementalSyncService 统一负责。</p>
 */
public final class CanalDocumentPlanner {

    /** 增量回查 MySQL 的数据源：查单届、查某竞赛全部届次、查全部有效届次。 */
    private final IncrementalContestSource source;
    /** 把 MySQL 行转换成 ES 文档，保证写入内容和全量同步使用同一套映射规则。 */
    private final ContestDocumentMapper mapper;

    public CanalDocumentPlanner(
            IncrementalContestSource source,
            ContestDocumentMapper mapper
    ) {
        this.source = source;
        this.mapper = mapper;
    }

    /**
     * 按表名路由事件。DDL 和未监听表返回空列表；
     * INSERT/UPDATE/DELETE 才进入具体规划。
     */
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

    /**
     * 竞赛主档变化会影响其全部届次文档。
     * 先 upsert 所有有效届次，再把历史 ID 中已不存在的文档删除。
     */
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

    /** 届次新增/修改回查完整行；已删除或失效则生成 delete。 */
    private List<DocumentChange> planEdition(long editionId) {
        return source.findEdition(editionId)
                .map(row -> List.of(DocumentChange.upsert(mapper.map(row))))
                .orElseGet(() -> List.of(DocumentChange.delete(Long.toString(editionId))));
    }

    /** 分类展示名变化会影响全部有效文档，因此一次性重建全部届次。 */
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

    /**
     * 判断事件是否属于真正的行级增删改。
     *
     * <p>Canal 还会产生 BEGIN/COMMIT/DDL 等元事件，这些不携带具体业务行变化，
     * 不能生成文档动作，直接忽略。</p>
     */
    private boolean isRowChange(CanalEntry.EventType eventType) {
        return eventType == CanalEntry.EventType.INSERT
                || eventType == CanalEntry.EventType.UPDATE
                || eventType == CanalEntry.EventType.DELETE;
    }
}

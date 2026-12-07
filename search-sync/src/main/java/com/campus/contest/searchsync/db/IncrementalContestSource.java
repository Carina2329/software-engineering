package com.campus.contest.searchsync.db;

import com.campus.contest.searchsync.model.ContestSearchRow;

import java.util.List;
import java.util.Optional;

/**
 * 增量事件需要的 MySQL 回查能力。
 *
 * <p>Canal 行数据只用来识别变化对象，真正的 ES 文档始终从 MySQL 重新查询，
 * 从而拿到竞赛、届次和分类字典组合后的完整数据。</p>
 */
public interface IncrementalContestSource extends ContestSearchSource {

    /** 根据 edition_id 查一篇仍在有效状态下的完整文档行。 */
    Optional<ContestSearchRow> findEdition(long editionId);

    /** 竞赛主档变化时，查询该竞赛下全部有效届次。 */
    List<ContestSearchRow> findEditionsByContest(long contestId);

    /** 查询该竞赛历史上出现过的全部 edition_id，用于删除失效文档。 */
    List<Long> findEditionIdsByContestIncludingDeleted(long contestId);

    /** 分类字典变化时，读取全部有效届次并重建分类相关展示字段。 */
    List<ContestSearchRow> findAllActiveEditions();
}

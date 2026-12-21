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

    /**
     * 根据 edition_id 查一篇仍在有效状态下的完整文档行。
     *
     * <p>这里同时过滤届次和所属竞赛的 deleted=0；返回 empty 就表示文档应从 ES 删除。</p>
     */
    Optional<ContestSearchRow> findEdition(long editionId);

    /** 竞赛主档变化时，查询该竞赛下全部有效届次，用于批量 rebuild。 */
    List<ContestSearchRow> findEditionsByContest(long contestId);

    /** 查询该竞赛历史上出现过的全部 edition_id（包括逻辑删除），用于计算需要删除的旧文档。 */
    List<Long> findEditionIdsByContestIncludingDeleted(long contestId);

    /** 分类字典变化时，读取全部有效届次并重建分类相关展示字段。 */
    List<ContestSearchRow> findAllActiveEditions();
}

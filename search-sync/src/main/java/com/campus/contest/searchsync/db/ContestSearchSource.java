package com.campus.contest.searchsync.db;

import com.campus.contest.searchsync.model.ContestSearchRow;

import java.util.List;

/**
 * 全量导入所需的 MySQL 只读数据源。
 *
 * <p>分页使用 edition_id keyset，而不是 page/offset，这样全量扫描时即使
 * 数据持续增长也不会因偏移量变化而漏读或重复。</p>
 */
public interface ContestSearchSource {

    /** 返回当前全部有效“竞赛 + 届次”文档数。 */
    long count();

    /**
     * 读取 edition_id 大于指定值的一批有效届次。
     *
     * @param editionIdExclusive 上一批最后一条 edition_id
     * @param limit              本批最大数量
     */
    List<ContestSearchRow> fetchAfter(long editionIdExclusive, int limit);
}

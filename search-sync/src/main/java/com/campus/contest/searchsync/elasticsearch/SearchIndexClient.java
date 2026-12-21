package com.campus.contest.searchsync.elasticsearch;

import com.campus.contest.searchsync.model.ContestSearchDocument;

import java.util.List;

/**
 * 全量索引生命周期接口。
 *
 * <p>抽象出接口后，SearchIndexBootstrapService 的测试可以验证
 * “数量一致后才切 alias”等顺序，而不必每个测试都启动真实 ES。</p>
 */
public interface SearchIndexClient {

    /** 探测 ES 是否可访问；只在根路径返回 2xx 时为 true。 */
    boolean ping();

    /** 判断指定物理索引是否存在；HEAD 返回 404 视为不存在。 */
    boolean indexExists(String index);

    /** 查询别名当前指向的所有物理索引；别名不存在时返回空列表。 */
    List<String> resolveAlias(String alias);

    /** 使用冻结 mapping JSON 创建版本化物理索引。 */
    void createIndex(String index, String definitionJson);

    /** 给物理索引添加别名；主要供初始化或测试使用。 */
    void addAlias(String index, String alias);

    /** 批量写入文档；实现必须检查逐条 item 错误，不能只看 HTTP 200。 */
    void bulkIndex(String index, List<ContestSearchDocument> documents);

    /** 执行 ES refresh，让随后的 count 能立即看到刚写入的文档。 */
    void refresh(String index);

    /** 返回物理索引当前文档数量。 */
    long count(String index);

    /** 在一个 _aliases 请求中移除旧索引并添加新索引，避免查询看到空档。 */
    void switchAlias(String alias, String newIndex, List<String> oldIndices);

    /** 删除指定物理索引；404 视为已经删除。 */
    void deleteIndex(String index);
}

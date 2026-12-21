package com.campus.contest.module.knowledge.enums;

/**
 * 知识库文档生命周期状态。
 *
 * <p>正常流转：UPLOADED → PARSING → EMBEDDED → READY → PUBLISHED；
 * 任一步骤失败置为 FAILED；新版本发布成功后旧版本置为 ARCHIVED。
 * 线上检索只保留 PUBLISHED 状态的文档切片。</p>
 */
public enum KnowledgeDocStatus {
    /** 已落库元数据并保存原件，尚未开始解析切片。 */
    UPLOADED,
    /** 正在解析文本并切片。 */
    PARSING,
    /** 切片已写入数据库且向量化完成，等待写入 ES staging 索引。 */
    EMBEDDED,
    /** staging 索引写入并校验通过，等待发布切换别名。 */
    READY,
    /** 已通过 live 别名对外提供检索，是唯一可被检索命中的状态。 */
    PUBLISHED,
    /** 入库或发布失败，可被后续同内容入库复用该记录并重试。 */
    FAILED,
    /** 旧版本已被新版本替代，不再可检索。 */
    ARCHIVED
}

package com.campus.contest.module.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库切片实体，对应 {@code knowledge_chunk} 表。
 *
 * <p>每条记录是某个文档版本切出的一个 chunk，入库时随文档版本写入数据库。
 * {@link #chunkKey()} 生成稳定的业务键，并作为 ES 索引文档的 {@code _id}，
 * 使同一版本重复写入时可以幂等覆盖，而不是产生重复文档。</p>
 */
@Data
@TableName("knowledge_chunk")
public class KnowledgeChunkDO {

    /** 切片主键，数据库自增。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属知识库文档 ID，关联 {@code knowledge_doc.id}。 */
    private Long docId;
    /** 文档版本号，同一标题+范围下内容变化重新入库时递增，用于区分新旧切片。 */
    private Integer docVersion;
    /** 切片在文档内的序号，从 1 开始。 */
    private Integer chunkNo;
    /** 切片所属章节路径，由标题栈拼接而成，无标题时为 null。 */
    private String sectionPath;
    /** 切片所在页码，v1 的 MD/TXT 切片不产生页码，固定为 null。 */
    private Integer pageNo;
    /** 切片正文内容，用于生成向量以及检索命中后的引用展示。 */
    private String content;
    /** 估算的 token 数，由切片器按字符数折算，用于长度与成本参考。 */
    private Integer tokenCount;
    /** 记录创建时间。 */
    private LocalDateTime createdAt;

    /**
     * 生成切片的业务键，格式为 {@code docId#docVersion#chunkNo}。
     *
     * <p>该值同时用作 ES 文档 {@code _id} 与检索结果中的 chunkKey，
     * 使重复入库同一版本时可以幂等覆盖而不是产生重复文档。</p>
     */
    public String chunkKey() {
        return docId + "#" + docVersion + "#" + chunkNo;
    }
}

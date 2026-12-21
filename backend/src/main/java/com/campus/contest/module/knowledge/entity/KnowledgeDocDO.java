package com.campus.contest.module.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库文档实体，对应 {@code knowledge_doc} 表。
 *
 * <p>一行代表某个范围下的一份 MD/TXT 文档的某个版本：保存原件存储位置、
 * 内容哈希、生命周期状态和生效时间。同一标题+范围下内容变化后重新入库会新增版本行，
 * 旧版本在发布成功后置为 ARCHIVED；内容未变化时按幂等直接复用已有记录。</p>
 */
@Data
@TableName("knowledge_doc")
public class KnowledgeDocDO {

    /** 文档主键，数据库自增，同时作为 staging 索引名的后缀。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 文档标题，未显式指定时取文件名去掉扩展名。 */
    private String title;
    /** 范围类型，取值见 {@link com.campus.contest.module.knowledge.enums.KnowledgeScopeType}。 */
    private String scopeType;
    /** 范围标识：GLOBAL 固定为 "0"，其余范围分别取省份编码、竞赛 ID、届次 ID 或学校 ID。 */
    private String scopeId;
    /** 省份范围编码，PROVINCE 范围使用。 */
    private String provinceCode;
    /** 关联竞赛 ID，CONTEST/EDITION 范围使用，用于构造索引安全字段。 */
    private Long contestId;
    /** 关联届次 ID，EDITION 范围使用，用于索引安全字段与届次上下文过滤。 */
    private Long editionId;
    /** 关联学校 ID，SCHOOL 范围使用，用于构造索引安全字段。 */
    private Long schoolId;
    /** 原件存储类型，取值为 "seaweedfs" 或 "local"。 */
    private String storageType;
    /** 原件在存储服务中的相对路径，按内容哈希命名便于复用。 */
    private String storagePath;
    /** 文件内容的 SHA-256 十六进制摘要，用于同范围同内容的幂等判定。 */
    private String sha256;
    /** 文件字节数。 */
    private Long fileSize;
    /** 上传时的原始文件名。 */
    private String originalName;
    /** 文件 MIME 类型，MD 为 text/markdown，TXT 为 text/plain。 */
    private String mimeType;
    /** 文档版本号，同一标题+范围下每次重新入库递增。 */
    private Integer version;
    /** 生命周期状态，取值见 {@link com.campus.contest.module.knowledge.enums.KnowledgeDocStatus}。 */
    private String status;
    /** 生效开始时间，为空表示立即生效。 */
    private LocalDateTime effectiveFrom;
    /** 生效结束时间，为空表示长期有效。 */
    private LocalDateTime effectiveTo;
    /** 上传人用户 ID，离线入库默认为 0。 */
    private Long uploadedBy;
    /** 发布成功时间，仅在状态变为 PUBLISHED 时写入。 */
    private LocalDateTime publishedAt;
    /** 记录创建时间。 */
    private LocalDateTime createdAt;
    /** 记录最近更新时间。 */
    private LocalDateTime updatedAt;
    /** 逻辑删除标记，MyBatis-Plus 自动在查询中追加未删除条件。 */
    @TableLogic
    private Integer deleted;
}

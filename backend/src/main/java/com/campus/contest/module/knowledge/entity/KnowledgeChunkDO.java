package com.campus.contest.module.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("knowledge_chunk")
public class KnowledgeChunkDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long docId;
    private Integer docVersion;
    private Integer chunkNo;
    private String sectionPath;
    private Integer pageNo;
    private String content;
    private Integer tokenCount;
    private LocalDateTime createdAt;

    public String chunkKey() {
        return docId + "#" + docVersion + "#" + chunkNo;
    }
}

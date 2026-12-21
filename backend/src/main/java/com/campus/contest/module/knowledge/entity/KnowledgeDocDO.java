package com.campus.contest.module.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("knowledge_doc")
public class KnowledgeDocDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String scopeType;
    private String scopeId;
    private String provinceCode;
    private Long contestId;
    private Long editionId;
    private Long schoolId;
    private String storageType;
    private String storagePath;
    private String sha256;
    private Long fileSize;
    private String originalName;
    private String mimeType;
    private Integer version;
    private String status;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private Long uploadedBy;
    private LocalDateTime publishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
}

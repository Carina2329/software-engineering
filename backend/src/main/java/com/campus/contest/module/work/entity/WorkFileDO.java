package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("work_file")
public class WorkFileDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long submissionId;
    private Long fileId;
    private Long submissionMaterialId;
    private Integer fileType;
    private Integer sortNo;
    private LocalDateTime createdAt;
    private Long createdBy;
    @Version
    private Integer version;
}

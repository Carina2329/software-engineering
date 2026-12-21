package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("edition_work_config")
public class EditionWorkConfigDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private Integer materialVersion;
    private LocalDateTime materialFrozenAt;
    private Integer rubricVersion;
    private LocalDateTime rubricFrozenAt;
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
}

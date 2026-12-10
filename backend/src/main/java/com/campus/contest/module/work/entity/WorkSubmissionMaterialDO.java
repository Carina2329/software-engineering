package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("work_submission_material")
public class WorkSubmissionMaterialDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long submissionId;
    private Long editionMaterialId;
    private String materialNameSnapshot;
    private String materialTypeSnapshot;
    private String materialModeSnapshot;
    private String visibilitySnapshot;
    private Integer sortNoSnapshot;
    private String urlValue;
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    @Version
    private Integer version;
}

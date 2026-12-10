package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("edition_work_material")
public class EditionWorkMaterialDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long configId;
    private String materialName;
    private String materialType;
    private String materialMode;
    private String visibility;
    private Integer sortNo;
    private String allowedExtensions;
    private Long maxFileSizeBytes;
    private Integer maxLength;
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

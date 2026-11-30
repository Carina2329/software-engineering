package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("contest_track")
public class ContestTrackDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private String trackName;
    private String trackDescription;
    private String topicMode;
    private String singleTopicTitle;
    private String singleTopicDescription;
    private Integer maxTeams;
    private Integer occupiedCount;
    private Integer status;
    private Integer isDefault;
    private Integer visible;
    private Integer sortOrder;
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

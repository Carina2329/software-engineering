package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("contest_topic")
public class ContestTopicDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private Long trackId;
    private String topicName;
    private String topicCode;
    private String topicDescription;
    private String direction;
    private Integer difficulty;
    private String techRequirement;
    private Integer maxTeams;
    private Integer chosenCount;
    private Integer status;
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

package com.campus.contest.module.team.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * team 表实体：记录队伍所属届次、队长、指导教师、当前报名、状态、成员数和乐观锁版本。
 */
@Data
@TableName("team")
public class TeamDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long editionId;
    private String teamName;
    private String teamCode;
    private Long leaderId;
    private Long teacherId;
    private Long currentRegistrationId;
    private Integer status;
    private Integer memberCount;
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

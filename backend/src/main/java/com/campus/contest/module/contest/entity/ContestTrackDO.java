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
/** 赛道配置表 contest_track 的持久化实体；同一届次可以有多个赛道。 */
public class ContestTrackDO {

    /** 赛道主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属届次 ID。 */
    private Long editionId;
    /** 赛道名称和说明。 */
    private String trackName;
    private String trackDescription;
    /** 赛道内容模式 NO_TOPIC/SINGLE_TOPIC/PRESET_TOPICS/SELF_PROPOSED。 */
    private String topicMode;
    /** 单赛题模式下的固定题目标题和描述。 */
    private String singleTopicTitle;
    private String singleTopicDescription;
    /** 赛道最多允许队伍数；null 表示不限额。 */
    private Integer maxTeams;
    /** 已占用队伍数，用于限额判断。 */
    private Integer occupiedCount;
    /** 是否启用。 */
    private Integer status;
    /** 是否为隐藏默认赛道（1 是/0 否）。 */
    private Integer isDefault;
    /** 是否对学生可见（1 可见/0 隐藏）。 */
    private Integer visible;
    /** 展示顺序。 */
    private Integer sortOrder;
    /** 创建和更新审计字段。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除与乐观锁。 */
    @TableLogic
    private Integer deleted;
    private LocalDateTime deletedAt;
    @Version
    private Integer version;
}

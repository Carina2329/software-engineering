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
/** 固定赛题表 contest_topic 的持久化实体；赛题属于某个赛道。 */
public class ContestTopicDO {

    /** 赛题主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属赛道 ID。 */
    private Long trackId;
    /** 赛题名称、编码、描述。 */
    private String topicName;
    private String topicCode;
    private String topicDescription;
    /** 状态：1 启用/0 停用。 */
    private Integer status;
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

package com.campus.contest.module.contest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("contest_milestone")
/** 届次赛程节点表 contest_milestone 的持久化实体。 */
public class ContestMilestoneDO {

    /** 节点主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属届次 ID。 */
    private Long editionId;
    /** 节点类型 REGISTER_END/WORK_END/REVIEW/PUBLISH。 */
    private String nodeType;
    /** 节点展示名称。 */
    private String nodeName;
    /** 节点开始和结束时间。 */
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    /** 是否启用：1 启用，0 禁用。 */
    private Integer enabled;
    /** 创建、更新审计字段。 */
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
